package com.bleperipheral.sim.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PeripheralStateTest {

    @Test
    fun clearsBluetoothDisabledErrorsWithoutRestartingPeripheral() {
        val stopped = PeripheralState(peripheralId = "test")
        val errors = listOf(
            BluetoothDisabledError.ACTIVATION_BLOCKED,
            BluetoothDisabledError.PERIPHERAL_STOPPED,
            BluetoothDisabledError.GATT_TABLE_RELEASED,
        )

        for (error in errors) {
            assertEquals(stopped, stopped.copy(lastError = error).withoutBluetoothDisabledError())
        }
    }

    @Test
    fun preservesUnrelatedError() {
        val state = PeripheralState(lastError = "GATT server 初始化失败")

        assertSame(state, state.withoutBluetoothDisabledError())
    }
}
