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
