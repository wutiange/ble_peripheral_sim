package com.bleperipheral.sim.core

/** 外设运行状态，驱动 UI 和前台通知。 */
data class PeripheralState(
    val running: Boolean = false,
    val advertising: Boolean = false,
    val connectedAddress: String? = null,
    val connectedBonded: Boolean = false,
    val mtu: Int = 23,
    val subscribedCharacteristics: Int = 0,
    val framesSent: Int = 0,
    val framesReceived: Int = 0,
    val lastError: String? = null,
    val adapterName: String? = null,
    val gattTableReady: Boolean = false,
    val peripheralId: String = "",
    val peripheralName: String = "",
    val peripheralVersion: String = "",
    val webUiUrl: String? = null,
    val webUiLocalUrl: String? = null,
    val webUiSessionCount: Int = 0,
)

internal object BluetoothDisabledError {
    const val ACTIVATION_BLOCKED = "蓝牙未开启，请先打开蓝牙"
    const val PERIPHERAL_STOPPED = "蓝牙已关闭，外设已停止"
    const val GATT_TABLE_RELEASED = "蓝牙已关闭，GATT 表已释放"
}

internal fun PeripheralState.withoutBluetoothDisabledError(): PeripheralState =
    when (lastError) {
        BluetoothDisabledError.ACTIVATION_BLOCKED,
        BluetoothDisabledError.PERIPHERAL_STOPPED,
        BluetoothDisabledError.GATT_TABLE_RELEASED,
        -> copy(lastError = null)
        else -> this
    }
