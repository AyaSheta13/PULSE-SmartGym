package com.ayasheta.pulsesmartgym.core.data.device.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.ayasheta.pulsesmartgym.core.model.device.DeviceCapabilities
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationError
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Android Bluetooth Low Energy transport backed by [BluetoothLeScanner] and [BluetoothGatt].
 *
 * Delegates GATT serialization and strict callback matching to [GattOperationQueue], ensures
 * lifecycle/command events are never silently dropped, and isolates stale callbacks by connection
 * token.
 */
class AndroidBleTransport(
    private val context: Context,
) : BleTransport {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _events = MutableSharedFlow<BleTransportEvent>(extraBufferCapacity = 256)
    override val events: Flow<BleTransportEvent> = _events.asSharedFlow()

    private val bluetoothManager: BluetoothManager?
        get() = appContext.getSystemService(BluetoothManager::class.java)

    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val gattTokenCounter = AtomicLong(0L)
    @Volatile
    private var activeGattToken: Long = 0L

    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    @Volatile
    private var bluetoothGatt: BluetoothGatt? = null
    @Volatile
    private var activeConfig: BleProtocolConfig = BleProtocolConfig.pulseImuV1Config()
    @Volatile
    private var userInitiatedDisconnect: Boolean = false

    private val gattQueue = GattOperationQueue(
        onAmbiguousSession = { token, reason -> handleAmbiguousGattSession(token, reason) },
    )
    private val timeoutJobsLock = Any()
    private val activeTimeoutJobs = HashMap<Long, Job>()
    private val servicesDiscoveryStarted = AtomicBoolean(false)
    private var mtuTimeoutJob: Job? = null
    private var bluetoothStateReceiverRegistered = false

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                scope.launch { stopScan() }
                closeGattOnly()
                emitLifecycleEvent(
                    BleTransportEvent.Error(
                        DeviceOperationError.BLUETOOTH_DISABLED,
                        "Bluetooth was turned off during BLE operation.",
                    ),
                )
            }
        }
    }

    override fun checkAvailabilityAndPermissions(): DeviceOperationResult {
        if (!appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            return DeviceOperationResult.Failure(
                error = DeviceOperationError.BLUETOOTH_UNAVAILABLE,
                message = "Bluetooth Low Energy hardware is unavailable on this device.",
            )
        }
        val adapter = bluetoothAdapter ?: return DeviceOperationResult.Failure(
            error = DeviceOperationError.BLUETOOTH_UNAVAILABLE,
            message = "Bluetooth adapter is unavailable.",
        )
        val requiredPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = requiredPermissions.filter { perm ->
            ContextCompat.checkSelfPermission(appContext, perm) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            return DeviceOperationResult.Failure(
                error = DeviceOperationError.PERMISSION_REQUIRED,
                message = "Missing Bluetooth runtime permissions: ${missing.joinToString()}",
            )
        }
        if (!adapter.isEnabled) {
            return DeviceOperationResult.Failure(
                error = DeviceOperationError.BLUETOOTH_DISABLED,
                message = "Bluetooth is turned off. Enable Bluetooth to scan or connect.",
            )
        }
        return DeviceOperationResult.Success
    }

    @SuppressLint("MissingPermission")
    override suspend fun startScan(config: BleProtocolConfig): DeviceOperationResult {
        val check = checkAvailabilityAndPermissions()
        if (check is DeviceOperationResult.Failure) return check
        activeConfig = config
        ensureBluetoothStateReceiverRegistered()
        val adapter = bluetoothAdapter ?: return DeviceOperationResult.Failure(
            DeviceOperationError.BLUETOOTH_UNAVAILABLE,
            message = "Bluetooth adapter unavailable.",
        )
        val leScanner = adapter.bluetoothLeScanner ?: return DeviceOperationResult.Failure(
            DeviceOperationError.BLUETOOTH_UNAVAILABLE,
            message = "BLE scanner unavailable.",
        )
        stopScan()
        scanner = leScanner
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val name = runCatching { result.scanRecord?.deviceName ?: device.name }.getOrNull()
                val matchesPrefix = config.deviceNamePrefixes.isEmpty() ||
                    (!name.isNullOrBlank() && config.deviceNamePrefixes.any { name.startsWith(it, ignoreCase = true) })
                if (!matchesPrefix && config.serviceUuid == null) return
                _events.tryEmit(
                    BleTransportEvent.DeviceDiscovered(
                        DeviceDescriptor(
                            id = device.address,
                            name = name ?: BleProtocolConfig.PULSE_IMU_DEVICE_NAME,
                            profileLabel = "BLE GATT",
                            rssiDbm = result.rssi,
                            signalLabel = "${result.rssi} dBm",
                            providerType = DeviceProviderType.REAL_BLE,
                            isSimulated = false,
                            capabilities = DeviceCapabilities(),
                        ),
                    ),
                )
            }

            override fun onScanFailed(errorCode: Int) {
                emitLifecycleEvent(
                    BleTransportEvent.Error(
                        DeviceOperationError.UNKNOWN,
                        "BLE scan failed with Android error code $errorCode",
                    ),
                )
            }
        }
        scanCallback = callback
        val filters = config.serviceUuid?.let { uuid ->
            runCatching {
                listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid.fromString(uuid)).build())
            }.getOrNull()
        }.orEmpty()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        return try {
            leScanner.startScan(filters, settings, callback)
            DeviceOperationResult.Success
        } catch (se: SecurityException) {
            scanCallback = null
            DeviceOperationResult.Failure(
                error = DeviceOperationError.PERMISSION_REQUIRED,
                message = "Bluetooth scan permission revoked: ${se.message}",
            )
        } catch (t: Throwable) {
            scanCallback = null
            DeviceOperationResult.Failure(
                error = DeviceOperationError.UNKNOWN,
                message = "Failed to start BLE scan: ${t.message}",
            )
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun stopScan(): DeviceOperationResult {
        val callback = scanCallback
        if (callback != null) {
            runCatching { scanner?.stopScan(callback) }
            scanCallback = null
        }
        return DeviceOperationResult.Success
    }

    @SuppressLint("MissingPermission")
    override suspend fun connect(deviceId: String, config: BleProtocolConfig): DeviceOperationResult {
        val check = checkAvailabilityAndPermissions()
        if (check is DeviceOperationResult.Failure) return check
        activeConfig = config
        ensureBluetoothStateReceiverRegistered()
        stopScan()
        val adapter = bluetoothAdapter ?: return DeviceOperationResult.Failure(
            DeviceOperationError.BLUETOOTH_UNAVAILABLE,
            message = "Bluetooth adapter unavailable.",
        )
        val remoteDevice: BluetoothDevice = try {
            adapter.getRemoteDevice(deviceId)
        } catch (_: IllegalArgumentException) {
            return DeviceOperationResult.Failure(
                DeviceOperationError.DEVICE_NOT_FOUND,
                message = "Invalid BLE device address: $deviceId",
            )
        }
        closeGattOnly()
        userInitiatedDisconnect = false
        servicesDiscoveryStarted.set(false)
        val token = gattTokenCounter.incrementAndGet()
        activeGattToken = token
        return try {
            val gatt = remoteDevice.connectGatt(
                appContext,
                false,
                createGattCallback(token),
                BluetoothDevice.TRANSPORT_LE,
            )
            if (gatt == null) {
                DeviceOperationResult.Failure(
                    error = DeviceOperationError.HANDSHAKE_FAILED,
                    message = "connectGatt returned null for $deviceId",
                )
            } else {
                bluetoothGatt = gatt
                DeviceOperationResult.Success
            }
        } catch (se: SecurityException) {
            DeviceOperationResult.Failure(
                error = DeviceOperationError.PERMISSION_REQUIRED,
                message = "Bluetooth connect permission revoked: ${se.message}",
            )
        } catch (t: Throwable) {
            DeviceOperationResult.Failure(
                error = DeviceOperationError.UNKNOWN,
                message = "Failed to initiate GATT connection: ${t.message}",
            )
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun disconnect(): DeviceOperationResult {
        userInitiatedDisconnect = true
        runCatching { bluetoothGatt?.disconnect() }
        closeGattOnly()
        return DeviceOperationResult.Success
    }

    @SuppressLint("MissingPermission")
    override suspend fun writeCommand(characteristicUuid: String, payload: ByteArray): Boolean {
        val check = checkAvailabilityAndPermissions()
        if (check is DeviceOperationResult.Failure) return false
        val gatt = bluetoothGatt ?: return false
        val token = activeGattToken
        val serviceUuid = activeConfig.serviceUuid ?: return false
        val service = runCatching { gatt.getService(UUID.fromString(serviceUuid)) }.getOrNull() ?: return false
        val char = runCatching { service.getCharacteristic(UUID.fromString(characteristicUuid)) }.getOrNull() ?: return false
        val supportsWrite =
            (char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
                (char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        if (!supportsWrite) return false

        val writeType = if ((char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }

        val deferred = CompletableDeferred<Boolean>()
        val payloadCopy = payload.copyOf()
        val opId = gattQueue.enqueue(
            token = token,
            kind = GattOpKind.WRITE_CHARACTERISTIC,
            characteristicUuid = characteristicUuid,
            description = "Write $characteristicUuid",
            initiate = { id ->
                scheduleOperationTimeout(id, token)
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeCharacteristic(char, payloadCopy, writeType) ==
                            android.bluetooth.BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        run {
                            char.value = payloadCopy
                            char.writeType = writeType
                            gatt.writeCharacteristic(char)
                        }
                    }
                }.getOrDefault(false)
            },
            onComplete = { id, success, failReason ->
                cancelOperationTimeout(id)
                deferred.complete(success)
                if (!success && failReason != null) {
                    emitLifecycleEvent(
                        BleTransportEvent.CommandWriteCompleted(
                            characteristicUuid = characteristicUuid,
                            payload = payloadCopy,
                            success = false,
                            status = -1,
                        ),
                    )
                }
            },
        )
        return try {
            withTimeout(activeConfig.gattOperationTimeoutMs + 250L) {
                deferred.await()
            }
        } catch (ce: CancellationException) {
            when (gattQueue.cancel(opId, "Write canceled or caller timed out")) {
                GattCancelResult.REMOVED_BEFORE_DISPATCH, GattCancelResult.NOT_FOUND -> Unit
                GattCancelResult.IN_FLIGHT_AMBIGUOUS -> {
                    handleAmbiguousGattSession(token, "Write $characteristicUuid canceled while in flight")
                }
            }
            if (ce !is TimeoutCancellationException) throw ce
            false
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun readCharacteristic(characteristicUuid: String): Boolean {
        val check = checkAvailabilityAndPermissions()
        if (check is DeviceOperationResult.Failure) return false
        val gatt = bluetoothGatt ?: return false
        val token = activeGattToken
        val serviceUuid = activeConfig.serviceUuid ?: return false
        val service = runCatching { gatt.getService(UUID.fromString(serviceUuid)) }.getOrNull() ?: return false
        val char = runCatching { service.getCharacteristic(UUID.fromString(characteristicUuid)) }.getOrNull() ?: return false
        if ((char.properties and BluetoothGattCharacteristic.PROPERTY_READ) == 0) return false

        val deferred = CompletableDeferred<Boolean>()
        val opId = gattQueue.enqueue(
            token = token,
            kind = GattOpKind.READ_CHARACTERISTIC,
            characteristicUuid = characteristicUuid,
            description = "Read $characteristicUuid",
            initiate = { id ->
                scheduleOperationTimeout(id, token)
                runCatching { gatt.readCharacteristic(char) }.getOrDefault(false)
            },
            onComplete = { id, success, _ ->
                cancelOperationTimeout(id)
                deferred.complete(success)
            },
        )
        return try {
            withTimeout(activeConfig.gattOperationTimeoutMs + 250L) {
                deferred.await()
            }
        } catch (ce: CancellationException) {
            when (gattQueue.cancel(opId, "Read canceled or caller timed out")) {
                GattCancelResult.REMOVED_BEFORE_DISPATCH, GattCancelResult.NOT_FOUND -> Unit
                GattCancelResult.IN_FLIGHT_AMBIGUOUS -> {
                    handleAmbiguousGattSession(token, "Read $characteristicUuid canceled while in flight")
                }
            }
            if (ce !is TimeoutCancellationException) throw ce
            false
        }
    }

    override fun close() {
        runCatching {
            scanCallback?.let { cb -> scanner?.stopScan(cb) }
        }
        scanCallback = null
        unregisterBluetoothStateReceiver()
        closeGattOnly()
    }

    private fun emitLifecycleEvent(event: BleTransportEvent) {
        if (!_events.tryEmit(event)) {
            scope.launch { _events.emit(event) }
        }
    }

    private fun emitNotificationOrCountOverflow(event: BleTransportEvent.NotificationReceived) {
        if (!_events.tryEmit(event)) {
            emitLifecycleEvent(BleTransportEvent.TransportOverflow(1L, connectionToken = event.connectionToken))
        }
    }

    private fun ensureBluetoothStateReceiverRegistered() {
        if (!bluetoothStateReceiverRegistered) {
            val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
            ContextCompat.registerReceiver(
                appContext,
                bluetoothStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            bluetoothStateReceiverRegistered = true
        }
    }

    private fun unregisterBluetoothStateReceiver() {
        if (bluetoothStateReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(bluetoothStateReceiver) }
            bluetoothStateReceiverRegistered = false
        }
    }

    private val gattCloseLock = Any()

    private fun handleAmbiguousGattSession(token: Long, reason: String) {
        if (token != activeGattToken) return
        closeGattOnly(expectedToken = token)
        emitLifecycleEvent(
            BleTransportEvent.Error(
                DeviceOperationError.HANDSHAKE_FAILED,
                reason,
                connectionToken = token,
            ),
        )
    }

    @SuppressLint("MissingPermission")
    private fun closeGattOnly(expectedToken: Long? = null) {
        val prevGatt: BluetoothGatt?
        val prevToken: Long
        synchronized(gattCloseLock) {
            if (expectedToken != null && expectedToken != activeGattToken) return
            prevToken = activeGattToken
            activeGattToken = gattTokenCounter.incrementAndGet()
            prevGatt = bluetoothGatt
            bluetoothGatt = null
            mtuTimeoutJob?.cancel()
            mtuTimeoutJob = null
            servicesDiscoveryStarted.set(false)
            synchronized(timeoutJobsLock) {
                activeTimeoutJobs.values.forEach { it.cancel() }
                activeTimeoutJobs.clear()
            }
        }
        gattQueue.invalidateToken(prevToken, "GATT connection closed")
        runCatching { prevGatt?.close() }
    }

    private fun scheduleOperationTimeout(operationId: Long, token: Long) {
        val job = scope.launch {
            delay(activeConfig.gattOperationTimeoutMs)
            if (token == activeGattToken) {
                gattQueue.onTimeout(operationId, token)
            }
        }
        synchronized(timeoutJobsLock) {
            activeTimeoutJobs[operationId] = job
        }
    }

    private fun cancelOperationTimeout(operationId: Long) {
        synchronized(timeoutJobsLock) {
            activeTimeoutJobs.remove(operationId)?.cancel()
        }
    }

    @SuppressLint("MissingPermission")
    private fun enqueueSubscription(
        gatt: BluetoothGatt,
        token: Long,
        characteristic: BluetoothGattCharacteristic,
        label: String,
    ): Boolean {
        val supportsNotify = (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
        val supportsIndicate = (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
        if (!supportsNotify && !supportsIndicate) {
            emitLifecycleEvent(
                BleTransportEvent.Error(
                    DeviceOperationError.HANDSHAKE_FAILED,
                    "Characteristic ${characteristic.uuid} does not support NOTIFY or INDICATE.",
                ),
            )
            return false
        }
        val cccd = characteristic.getDescriptor(CCCD_UUID)
        if (cccd == null) {
            emitLifecycleEvent(
                BleTransportEvent.Error(
                    DeviceOperationError.HANDSHAKE_FAILED,
                    "Missing CCCD descriptor 0x2902 on ${characteristic.uuid}.",
                ),
            )
            return false
        }
        val enableValue = if (supportsIndicate && !supportsNotify) {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        }
        val charUuid = characteristic.uuid.toString()
        gattQueue.enqueue(
            token = token,
            kind = GattOpKind.SUBSCRIBE_CCCD,
            characteristicUuid = charUuid,
            descriptorUuid = CCCD_UUID.toString(),
            description = "Subscribe $label ($charUuid)",
            initiate = { id ->
                scheduleOperationTimeout(id, token)
                val notifEnabled = runCatching { gatt.setCharacteristicNotification(characteristic, true) }.getOrDefault(false)
                if (!notifEnabled) {
                    false
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching {
                        gatt.writeDescriptor(cccd, enableValue) ==
                            android.bluetooth.BluetoothStatusCodes.SUCCESS
                    }.getOrDefault(false)
                } else {
                    @Suppress("DEPRECATION")
                    runCatching {
                        cccd.value = enableValue
                        gatt.writeDescriptor(cccd)
                    }.getOrDefault(false)
                }
            },
            onComplete = { id, success, failReason ->
                cancelOperationTimeout(id)
                if (!success) {
                    emitLifecycleEvent(
                        BleTransportEvent.Error(
                            DeviceOperationError.HANDSHAKE_FAILED,
                            failReason ?: "Subscription failed for $charUuid",
                        ),
                    )
                }
            },
        )
        return true
    }

    @SuppressLint("MissingPermission")
    private fun startServiceDiscoveryOnce(gatt: BluetoothGatt, token: Long) {
        if (token != activeGattToken) return
        if (servicesDiscoveryStarted.compareAndSet(false, true)) {
            val started = runCatching { gatt.discoverServices() }.getOrDefault(false)
            if (!started) {
                emitLifecycleEvent(
                    BleTransportEvent.Error(
                        DeviceOperationError.HANDSHAKE_FAILED,
                        "Failed to start GATT service discovery.",
                    ),
                )
            }
        }
    }

    private fun createGattCallback(token: Long): BluetoothGattCallback = object : BluetoothGattCallback() {
        private fun isCurrentGatt(gatt: BluetoothGatt): Boolean =
            token == activeGattToken && gatt === bluetoothGatt

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (!isCurrentGatt(gatt)) return
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                val devName = runCatching { gatt.device.name }.getOrNull()
                emitLifecycleEvent(BleTransportEvent.GattConnected(gatt.device.address, devName, connectionToken = token))
                val mtuRequested = runCatching { gatt.requestMtu(activeConfig.requestedMtu) }.getOrDefault(false)
                if (!mtuRequested) {
                    emitLifecycleEvent(BleTransportEvent.MtuNegotiated(mtu = DEFAULT_ATT_MTU, maxPayloadBytes = DEFAULT_ATT_MTU - 3, connectionToken = token))
                    startServiceDiscoveryOnce(gatt, token)
                } else {
                    mtuTimeoutJob?.cancel()
                    mtuTimeoutJob = scope.launch {
                        delay(activeConfig.gattOperationTimeoutMs)
                        if (isCurrentGatt(gatt) && !servicesDiscoveryStarted.get()) {
                            emitLifecycleEvent(BleTransportEvent.MtuNegotiated(mtu = DEFAULT_ATT_MTU, maxPayloadBytes = DEFAULT_ATT_MTU - 3, connectionToken = token))
                            startServiceDiscoveryOnce(gatt, token)
                        }
                    }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val unexpected = !userInitiatedDisconnect
                closeGattOnly(expectedToken = token)
                emitLifecycleEvent(BleTransportEvent.Disconnected(status = status, unexpected = unexpected, connectionToken = token))
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (!isCurrentGatt(gatt)) return
            mtuTimeoutJob?.cancel()
            mtuTimeoutJob = null
            if (servicesDiscoveryStarted.get()) return
            val effectiveMtu = if (status == BluetoothGatt.GATT_SUCCESS && mtu >= DEFAULT_ATT_MTU) mtu else DEFAULT_ATT_MTU
            emitLifecycleEvent(BleTransportEvent.MtuNegotiated(mtu = effectiveMtu, maxPayloadBytes = effectiveMtu - 3, connectionToken = token))
            startServiceDiscoveryOnce(gatt, token)
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (!isCurrentGatt(gatt)) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                emitLifecycleEvent(
                    BleTransportEvent.Error(
                        DeviceOperationError.HANDSHAKE_FAILED,
                        "GATT service discovery failed (status=$status)",
                    ),
                )
                return
            }
            val discoveredUuids = gatt.services.map { it.uuid.toString() }
            emitLifecycleEvent(BleTransportEvent.ServicesDiscovered(discoveredUuids))

            val targetServiceUuid = activeConfig.serviceUuid
            val imuDataCharUuid = activeConfig.telemetryCharacteristicUuid
            val controlStatusCharUuid = activeConfig.commandCharacteristicUuid
            if (targetServiceUuid.isNullOrBlank() || imuDataCharUuid.isNullOrBlank()) {
                emitLifecycleEvent(
                    BleTransportEvent.Error(
                        DeviceOperationError.PROTOCOL_NOT_CONFIGURED,
                        "Service/characteristic UUIDs are not configured.",
                    ),
                )
                return
            }
            val service = runCatching { gatt.getService(UUID.fromString(targetServiceUuid)) }.getOrNull()
            if (service == null) {
                emitLifecycleEvent(
                    BleTransportEvent.Error(
                        DeviceOperationError.HANDSHAKE_FAILED,
                        "Required PULSE service $targetServiceUuid not found on device.",
                    ),
                )
                return
            }

            if (activeConfig.protocolFamily == BleProtocolFamily.PULSE_IMU_V1) {
                if (controlStatusCharUuid.isNullOrBlank()) {
                    emitLifecycleEvent(
                        BleTransportEvent.Error(
                            DeviceOperationError.PROTOCOL_NOT_CONFIGURED,
                            "Control & Status characteristic UUID is not configured.",
                        ),
                    )
                    return
                }
                val controlChar = runCatching { service.getCharacteristic(UUID.fromString(controlStatusCharUuid)) }.getOrNull()
                val imuChar = runCatching { service.getCharacteristic(UUID.fromString(imuDataCharUuid)) }.getOrNull()
                if (controlChar == null || imuChar == null) {
                    emitLifecycleEvent(
                        BleTransportEvent.Error(
                            DeviceOperationError.HANDSHAKE_FAILED,
                            "Missing required PULSE characteristics (control=$controlStatusCharUuid, imu=$imuDataCharUuid).",
                        ),
                    )
                    return
                }
                if (!enqueueSubscription(gatt, token, controlChar, "Control & Status")) return
                if (!enqueueSubscription(gatt, token, imuChar, "IMU Data")) return

                // Initial status read queued strictly after both CCCD subscriptions
                if ((controlChar.properties and BluetoothGattCharacteristic.PROPERTY_READ) == 0) {
                    emitLifecycleEvent(
                        BleTransportEvent.Error(
                            DeviceOperationError.HANDSHAKE_FAILED,
                            "Control & Status characteristic $controlStatusCharUuid is not readable.",
                        ),
                    )
                    return
                }
                gattQueue.enqueue(
                    token = token,
                    kind = GattOpKind.READ_CHARACTERISTIC,
                    characteristicUuid = controlStatusCharUuid,
                    description = "Initial Control & Status read ($controlStatusCharUuid)",
                    initiate = { id ->
                        scheduleOperationTimeout(id, token)
                        runCatching { gatt.readCharacteristic(controlChar) }.getOrDefault(false)
                    },
                    onComplete = { id, success, failReason ->
                        cancelOperationTimeout(id)
                        if (!success) {
                            emitLifecycleEvent(
                                BleTransportEvent.Error(
                                    DeviceOperationError.HANDSHAKE_FAILED,
                                    failReason ?: "Initial status read failed",
                                ),
                            )
                        }
                    },
                )
            } else {
                val characteristic = runCatching { service.getCharacteristic(UUID.fromString(imuDataCharUuid)) }.getOrNull()
                if (characteristic == null) {
                    emitLifecycleEvent(
                        BleTransportEvent.Error(
                            DeviceOperationError.HANDSHAKE_FAILED,
                            "Expected telemetry characteristic $imuDataCharUuid not found on device.",
                        ),
                    )
                    return
                }
                enqueueSubscription(gatt, token, characteristic, "Telemetry")
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            if (!isCurrentGatt(gatt)) return
            val charUuid = descriptor.characteristic.uuid.toString()
            val descUuid = descriptor.uuid.toString()
            val res = gattQueue.onDescriptorWrite(
                token = token,
                characteristicUuid = charUuid,
                descriptorUuid = descUuid,
                gattStatus = status,
                successStatus = BluetoothGatt.GATT_SUCCESS,
            )
            if (res.status == CallbackMatchStatus.MATCHED_SUCCESS) {
                emitLifecycleEvent(BleTransportEvent.NotificationsSubscribed(charUuid, connectionToken = token))
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            if (!isCurrentGatt(gatt)) return
            val charUuid = characteristic.uuid.toString()
            val res = gattQueue.onCharacteristicRead(
                token = token,
                characteristicUuid = charUuid,
                gattStatus = status,
                successStatus = BluetoothGatt.GATT_SUCCESS,
            )
            if (res.status == CallbackMatchStatus.MATCHED_SUCCESS) {
                emitLifecycleEvent(
                    BleTransportEvent.CharacteristicRead(
                        characteristicUuid = charUuid,
                        payload = value.copyOf(),
                        connectionToken = token,
                    ),
                )
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (!isCurrentGatt(gatt)) return
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value?.copyOf() ?: ByteArray(0)
                val charUuid = characteristic.uuid.toString()
                val res = gattQueue.onCharacteristicRead(
                    token = token,
                    characteristicUuid = charUuid,
                    gattStatus = status,
                    successStatus = BluetoothGatt.GATT_SUCCESS,
                )
                if (res.status == CallbackMatchStatus.MATCHED_SUCCESS) {
                    emitLifecycleEvent(
                        BleTransportEvent.CharacteristicRead(
                            characteristicUuid = charUuid,
                            payload = bytes,
                            connectionToken = token,
                        ),
                    )
                }
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (!isCurrentGatt(gatt)) return
            val charUuid = characteristic.uuid.toString()
            val res = gattQueue.onCharacteristicWrite(
                token = token,
                characteristicUuid = charUuid,
                gattStatus = status,
                successStatus = BluetoothGatt.GATT_SUCCESS,
            )
            if (res.status == CallbackMatchStatus.MATCHED_SUCCESS || res.status == CallbackMatchStatus.MATCHED_FAILURE) {
                emitLifecycleEvent(
                    BleTransportEvent.CommandWriteCompleted(
                        characteristicUuid = charUuid,
                        payload = ByteArray(0),
                        success = res.status == CallbackMatchStatus.MATCHED_SUCCESS,
                        status = status,
                        connectionToken = token,
                    ),
                )
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (!isCurrentGatt(gatt)) return
            emitNotificationOrCountOverflow(
                BleTransportEvent.NotificationReceived(
                    characteristicUuid = characteristic.uuid.toString(),
                    payload = value.copyOf(),
                    connectionToken = token,
                ),
            )
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (!isCurrentGatt(gatt)) return
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value?.copyOf() ?: return
                emitNotificationOrCountOverflow(
                    BleTransportEvent.NotificationReceived(
                        characteristicUuid = characteristic.uuid.toString(),
                        payload = bytes,
                        connectionToken = token,
                    ),
                )
            }
        }
    }

    companion object {
        private const val DEFAULT_ATT_MTU: Int = 23
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
