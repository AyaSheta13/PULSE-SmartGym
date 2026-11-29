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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Android Bluetooth Low Energy transport backed by [BluetoothLeScanner] and [BluetoothGatt].
 *
 * Uses a serialized GATT operation queue with callback-based completion and per-operation timeouts
 * so descriptor writes, characteristic reads, and command writes never overlap.
 * Contains no UI or exercise/measurement business logic.
 */
class AndroidBleTransport(
    private val context: Context,
) : BleTransport {

    private sealed class GattOperation {
        abstract val description: String

        data class SubscribeCccd(
            val characteristic: BluetoothGattCharacteristic,
            val cccd: BluetoothGattDescriptor,
            val enableValue: ByteArray,
            override val description: String,
        ) : GattOperation()

        data class ReadCharacteristic(
            val characteristic: BluetoothGattCharacteristic,
            override val description: String,
        ) : GattOperation()

        data class WriteCharacteristic(
            val characteristic: BluetoothGattCharacteristic,
            val payload: ByteArray,
            val completion: CompletableDeferred<Boolean>? = null,
            override val description: String,
        ) : GattOperation()
    }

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

    private val queueLock = Any()
    private val operationQueue = ArrayDeque<GattOperation>()
    private var activeOperation: GattOperation? = null
    private var activeOperationTimeoutJob: Job? = null
    private var mtuTimeoutJob: Job? = null
    private var bluetoothStateReceiverRegistered = false

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                scope.launch { stopScan() }
                closeGattOnly()
                _events.tryEmit(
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
                val name = result.scanRecord?.deviceName ?: device.name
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
                _events.tryEmit(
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
        leScanner.startScan(filters, settings, callback)
        return DeviceOperationResult.Success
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
        val token = gattTokenCounter.incrementAndGet()
        activeGattToken = token
        bluetoothGatt = remoteDevice.connectGatt(
            appContext,
            false,
            createGattCallback(token),
            BluetoothDevice.TRANSPORT_LE,
        )
        return DeviceOperationResult.Success
    }

    @SuppressLint("MissingPermission")
    override suspend fun disconnect(): DeviceOperationResult {
        userInitiatedDisconnect = true
        bluetoothGatt?.disconnect()
        closeGattOnly()
        return DeviceOperationResult.Success
    }

    override suspend fun writeCommand(characteristicUuid: String, payload: ByteArray): Boolean {
        val check = checkAvailabilityAndPermissions()
        if (check is DeviceOperationResult.Failure) return false
        val gatt = bluetoothGatt ?: return false
        val serviceUuid = activeConfig.serviceUuid ?: return false
        val service = runCatching { gatt.getService(UUID.fromString(serviceUuid)) }.getOrNull() ?: return false
        val char = runCatching { service.getCharacteristic(UUID.fromString(characteristicUuid)) }.getOrNull() ?: return false
        val deferred = CompletableDeferred<Boolean>()
        enqueueOperation(
            GattOperation.WriteCharacteristic(
                characteristic = char,
                payload = payload.copyOf(),
                completion = deferred,
                description = "Write ${char.uuid}",
            ),
        )
        return withTimeoutOrNull(activeConfig.gattOperationTimeoutMs + 500L) {
            deferred.await()
        } ?: false
    }

    override suspend fun readCharacteristic(characteristicUuid: String): Boolean {
        val check = checkAvailabilityAndPermissions()
        if (check is DeviceOperationResult.Failure) return false
        val gatt = bluetoothGatt ?: return false
        val serviceUuid = activeConfig.serviceUuid ?: return false
        val service = runCatching { gatt.getService(UUID.fromString(serviceUuid)) }.getOrNull() ?: return false
        val char = runCatching { service.getCharacteristic(UUID.fromString(characteristicUuid)) }.getOrNull() ?: return false
        enqueueOperation(
            GattOperation.ReadCharacteristic(
                characteristic = char,
                description = "Read ${char.uuid}",
            ),
        )
        return true
    }

    override fun close() {
        runCatching {
            scanCallback?.let { cb -> scanner?.stopScan(cb) }
        }
        scanCallback = null
        unregisterBluetoothStateReceiver()
        closeGattOnly()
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

    @SuppressLint("MissingPermission")
    private fun closeGattOnly() {
        mtuTimeoutJob?.cancel()
        mtuTimeoutJob = null
        clearOperationQueue()
        activeGattToken = gattTokenCounter.incrementAndGet()
        runCatching { bluetoothGatt?.close() }
        bluetoothGatt = null
    }

    private fun clearOperationQueue() {
        activeOperationTimeoutJob?.cancel()
        activeOperationTimeoutJob = null
        synchronized(queueLock) {
            (activeOperation as? GattOperation.WriteCharacteristic)?.completion?.complete(false)
            activeOperation = null
            while (operationQueue.isNotEmpty()) {
                val op = operationQueue.removeFirst()
                (op as? GattOperation.WriteCharacteristic)?.completion?.complete(false)
            }
        }
    }

    private fun enqueueOperation(operation: GattOperation) {
        val shouldStart: Boolean
        synchronized(queueLock) {
            operationQueue.addLast(operation)
            shouldStart = activeOperation == null
        }
        if (shouldStart) {
            processNextOperation()
        }
    }

    @SuppressLint("MissingPermission")
    private fun processNextOperation() {
        val op: GattOperation
        synchronized(queueLock) {
            if (activeOperation != null || operationQueue.isEmpty()) return
            op = operationQueue.removeFirst()
            activeOperation = op
        }
        val gatt = bluetoothGatt
        if (gatt == null) {
            completeActiveOperation(success = false, failMessage = "GATT disconnected before ${op.description}")
            return
        }

        val token = activeGattToken
        activeOperationTimeoutJob?.cancel()
        activeOperationTimeoutJob = scope.launch {
            delay(activeConfig.gattOperationTimeoutMs)
            if (token == activeGattToken) {
                completeActiveOperation(
                    success = false,
                    failMessage = "GATT operation timed out: ${op.description}",
                )
            }
        }

        val initiated = when (op) {
            is GattOperation.SubscribeCccd -> {
                gatt.setCharacteristicNotification(op.characteristic, true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(op.cccd, op.enableValue) ==
                        android.bluetooth.BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    run {
                        op.cccd.value = op.enableValue
                        gatt.writeDescriptor(op.cccd)
                    }
                }
            }
            is GattOperation.ReadCharacteristic -> {
                gatt.readCharacteristic(op.characteristic)
            }
            is GattOperation.WriteCharacteristic -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeCharacteristic(
                        op.characteristic,
                        op.payload,
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
                    ) == android.bluetooth.BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    run {
                        op.characteristic.value = op.payload
                        op.characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        gatt.writeCharacteristic(op.characteristic)
                    }
                }
            }
        }
        if (!initiated) {
            completeActiveOperation(
                success = false,
                failMessage = "Failed to initiate GATT operation: ${op.description}",
            )
        }
    }

    private fun completeActiveOperation(
        success: Boolean,
        failMessage: String? = null,
    ) {
        activeOperationTimeoutJob?.cancel()
        activeOperationTimeoutJob = null
        val completed: GattOperation?
        synchronized(queueLock) {
            completed = activeOperation
            activeOperation = null
        }
        if (completed is GattOperation.WriteCharacteristic) {
            completed.completion?.complete(success)
        }
        if (!success && failMessage != null) {
            if (completed is GattOperation.SubscribeCccd) {
                _events.tryEmit(
                    BleTransportEvent.Error(
                        DeviceOperationError.HANDSHAKE_FAILED,
                        failMessage,
                    ),
                )
                clearOperationQueue()
                return
            }
        }
        processNextOperation()
    }

    private fun createGattCallback(token: Long): BluetoothGattCallback = object : BluetoothGattCallback() {
        private fun isCurrentGatt(gatt: BluetoothGatt): Boolean =
            token == activeGattToken && gatt === bluetoothGatt

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (!isCurrentGatt(gatt)) return
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                _events.tryEmit(BleTransportEvent.GattConnected(gatt.device.address, gatt.device.name))
                val mtuRequested = runCatching { gatt.requestMtu(activeConfig.requestedMtu) }.getOrDefault(false)
                if (!mtuRequested) {
                    _events.tryEmit(BleTransportEvent.MtuNegotiated(mtu = DEFAULT_ATT_MTU, maxPayloadBytes = DEFAULT_ATT_MTU - 3))
                    gatt.discoverServices()
                } else {
                    mtuTimeoutJob?.cancel()
                    mtuTimeoutJob = scope.launch {
                        delay(activeConfig.gattOperationTimeoutMs)
                        if (isCurrentGatt(gatt)) {
                            _events.tryEmit(BleTransportEvent.MtuNegotiated(mtu = DEFAULT_ATT_MTU, maxPayloadBytes = DEFAULT_ATT_MTU - 3))
                            gatt.discoverServices()
                        }
                    }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val unexpected = !userInitiatedDisconnect
                closeGattOnly()
                _events.tryEmit(BleTransportEvent.Disconnected(status = status, unexpected = unexpected))
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (!isCurrentGatt(gatt)) return
            mtuTimeoutJob?.cancel()
            mtuTimeoutJob = null
            val effectiveMtu = if (status == BluetoothGatt.GATT_SUCCESS && mtu >= DEFAULT_ATT_MTU) mtu else DEFAULT_ATT_MTU
            _events.tryEmit(BleTransportEvent.MtuNegotiated(mtu = effectiveMtu, maxPayloadBytes = effectiveMtu - 3))
            gatt.discoverServices()
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (!isCurrentGatt(gatt)) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _events.tryEmit(
                    BleTransportEvent.Error(
                        DeviceOperationError.HANDSHAKE_FAILED,
                        "GATT service discovery failed (status=$status)",
                    ),
                )
                return
            }
            val discoveredUuids = gatt.services.map { it.uuid.toString() }
            _events.tryEmit(BleTransportEvent.ServicesDiscovered(discoveredUuids))

            val targetServiceUuid = activeConfig.serviceUuid
            val imuDataCharUuid = activeConfig.telemetryCharacteristicUuid
            val controlStatusCharUuid = activeConfig.commandCharacteristicUuid
            if (targetServiceUuid.isNullOrBlank() || imuDataCharUuid.isNullOrBlank()) {
                _events.tryEmit(
                    BleTransportEvent.Error(
                        DeviceOperationError.PROTOCOL_NOT_CONFIGURED,
                        "Service/characteristic UUIDs are not configured.",
                    ),
                )
                return
            }
            val service = runCatching { gatt.getService(UUID.fromString(targetServiceUuid)) }.getOrNull()
            if (service == null) {
                _events.tryEmit(
                    BleTransportEvent.Error(
                        DeviceOperationError.HANDSHAKE_FAILED,
                        "Required PULSE service $targetServiceUuid not found on device.",
                    ),
                )
                return
            }

            if (activeConfig.protocolFamily == BleProtocolFamily.PULSE_IMU_V1) {
                if (controlStatusCharUuid.isNullOrBlank()) {
                    _events.tryEmit(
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
                    _events.tryEmit(
                        BleTransportEvent.Error(
                            DeviceOperationError.HANDSHAKE_FAILED,
                            "Missing required PULSE characteristics (control=$controlStatusCharUuid, imu=$imuDataCharUuid).",
                        ),
                    )
                    return
                }
                val controlCccd = controlChar.getDescriptor(CCCD_UUID)
                val imuCccd = imuChar.getDescriptor(CCCD_UUID)
                if (controlCccd == null || imuCccd == null) {
                    _events.tryEmit(
                        BleTransportEvent.Error(
                            DeviceOperationError.HANDSHAKE_FAILED,
                            "Missing CCCD descriptor 0x2902 on PULSE characteristics.",
                        ),
                    )
                    return
                }
                enqueueOperation(
                    GattOperation.SubscribeCccd(
                        characteristic = controlChar,
                        cccd = controlCccd,
                        enableValue = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE,
                        description = "Subscribe Control & Status ($controlStatusCharUuid)",
                    ),
                )
                enqueueOperation(
                    GattOperation.SubscribeCccd(
                        characteristic = imuChar,
                        cccd = imuCccd,
                        enableValue = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE,
                        description = "Subscribe IMU Data ($imuDataCharUuid)",
                    ),
                )
                enqueueOperation(
                    GattOperation.ReadCharacteristic(
                        characteristic = controlChar,
                        description = "Initial Control & Status read ($controlStatusCharUuid)",
                    ),
                )
            } else {
                val characteristic = runCatching { service.getCharacteristic(UUID.fromString(imuDataCharUuid)) }.getOrNull()
                if (characteristic == null) {
                    _events.tryEmit(
                        BleTransportEvent.Error(
                            DeviceOperationError.HANDSHAKE_FAILED,
                            "Expected telemetry characteristic $imuDataCharUuid not found on device.",
                        ),
                    )
                    return
                }
                val cccd = characteristic.getDescriptor(CCCD_UUID)
                if (cccd != null) {
                    enqueueOperation(
                        GattOperation.SubscribeCccd(
                            characteristic = characteristic,
                            cccd = cccd,
                            enableValue = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE,
                            description = "Subscribe $imuDataCharUuid",
                        ),
                    )
                } else {
                    _events.tryEmit(
                        BleTransportEvent.Error(
                            DeviceOperationError.HANDSHAKE_FAILED,
                            "Missing CCCD descriptor 0x2902 on $imuDataCharUuid.",
                        ),
                    )
                }
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            if (!isCurrentGatt(gatt)) return
            if (descriptor.uuid == CCCD_UUID) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    _events.tryEmit(
                        BleTransportEvent.NotificationsSubscribed(descriptor.characteristic.uuid.toString()),
                    )
                    completeActiveOperation(success = true)
                } else {
                    completeActiveOperation(
                        success = false,
                        failMessage = "Failed to subscribe to ${descriptor.characteristic.uuid} (status=$status)",
                    )
                }
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            if (!isCurrentGatt(gatt)) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                _events.tryEmit(
                    BleTransportEvent.CharacteristicRead(
                        characteristicUuid = characteristic.uuid.toString(),
                        payload = value.copyOf(),
                    ),
                )
                completeActiveOperation(success = true)
            } else {
                completeActiveOperation(
                    success = false,
                    failMessage = "Characteristic read failed for ${characteristic.uuid} (status=$status)",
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
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    @Suppress("DEPRECATION")
                    val bytes = characteristic.value?.copyOf() ?: ByteArray(0)
                    _events.tryEmit(
                        BleTransportEvent.CharacteristicRead(
                            characteristicUuid = characteristic.uuid.toString(),
                            payload = bytes,
                        ),
                    )
                    completeActiveOperation(success = true)
                } else {
                    completeActiveOperation(
                        success = false,
                        failMessage = "Characteristic read failed for ${characteristic.uuid} (status=$status)",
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
            val op = synchronized(queueLock) { activeOperation } as? GattOperation.WriteCharacteristic
            val ok = status == BluetoothGatt.GATT_SUCCESS
            _events.tryEmit(
                BleTransportEvent.CommandWriteCompleted(
                    characteristicUuid = characteristic.uuid.toString(),
                    payload = op?.payload ?: ByteArray(0),
                    success = ok,
                    status = status,
                ),
            )
            completeActiveOperation(
                success = ok,
                failMessage = if (ok) null else "Command write failed (status=$status)",
            )
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (!isCurrentGatt(gatt)) return
            _events.tryEmit(
                BleTransportEvent.NotificationReceived(
                    characteristicUuid = characteristic.uuid.toString(),
                    payload = value.copyOf(),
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
                _events.tryEmit(
                    BleTransportEvent.NotificationReceived(
                        characteristicUuid = characteristic.uuid.toString(),
                        payload = bytes,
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
