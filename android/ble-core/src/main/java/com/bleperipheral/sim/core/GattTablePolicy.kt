package com.bleperipheral.sim.core

/** 判断现有 GATT 表能否跨外设启停复用。 */
internal object GattTablePolicy {

    fun shouldReuse(
        serverAvailable: Boolean,
        tableReady: Boolean,
        registrationPending: Boolean,
        forceRebuild: Boolean,
        builtProfileHash: String?,
        requestedProfileHash: String,
        servicesPresent: Boolean,
    ): Boolean = serverAvailable &&
        tableReady &&
        !registrationPending &&
        !forceRebuild &&
        builtProfileHash == requestedProfileHash &&
        servicesPresent
}
