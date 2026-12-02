package com.ayasheta.pulsesmartgym.core.data.device

import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DefaultDeviceRepositoryReleaseGatingTest {

    @Test
    fun releaseMode_defaultsToRealBleAndRejectsSimulation() {
        val repository = DefaultDeviceRepository(
            simulatedBleTransport = null,
            simulatedBleDataSource = null,
            allowSimulatedProvider = false,
        )

        assertEquals(DeviceProviderType.REAL_BLE, repository.activeProviderType.value)
        repository.selectProvider(DeviceProviderType.SIMULATED)
        assertEquals(DeviceProviderType.REAL_BLE, repository.activeProviderType.value)

        repository.setDemoSessionActive(true)
        assertFalse(repository.isDemoSessionActive.value)
    }
}
