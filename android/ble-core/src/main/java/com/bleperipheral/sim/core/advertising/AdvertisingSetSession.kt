package com.bleperipheral.sim.core.advertising

/** API-independent handle for an advertising set that can be paused and reused. */
internal interface AdvertisingSetSession {
    val hasSet: Boolean

    fun start(): Boolean

    fun pause()

    fun stop()
}
