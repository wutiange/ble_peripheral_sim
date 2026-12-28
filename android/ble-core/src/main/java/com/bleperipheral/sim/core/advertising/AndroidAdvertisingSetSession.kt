package com.bleperipheral.sim.core.advertising

import android.annotation.SuppressLint
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.BluetoothLeAdvertiser
import android.os.Build
import androidx.annotation.RequiresApi
import com.bleperipheral.sim.core.AdvertisingPolicySpec
import com.bleperipheral.sim.core.BlePeripheralServer
import com.bleperipheral.sim.core.gatt.GattProfileSpec

@RequiresApi(Build.VERSION_CODES.O)
internal fun createAdvertisingSetSession(
    server: BlePeripheralServer,
    sessionId: Long,
    advertiser: BluetoothLeAdvertiser,
    policy: AdvertisingPolicySpec,
    profile: GattProfileSpec,
): AdvertisingSetSession = AndroidAdvertisingSetSession(
    server = server,
    sessionId = sessionId,
    advertiser = advertiser,
    policy = policy,
    profile = profile,
)

@RequiresApi(Build.VERSION_CODES.O)
// The server checks BLE permissions before startup. These calls also handle permission revocation.
@SuppressLint("MissingPermission")
private class AndroidAdvertisingSetSession(
    private val server: BlePeripheralServer,
    private val sessionId: Long,
    private val advertiser: BluetoothLeAdvertiser,
    private val policy: AdvertisingPolicySpec,
    private val profile: GattProfileSpec,
) : AdvertisingSetSession {
    private var advertisingSet: AdvertisingSet? = null
    private var callback: AdvertisingSetCallback? = null
    private var stopping = false

    override val hasSet: Boolean
        get() = advertisingSet != null

    override fun start(): Boolean {
        val existing = advertisingSet
        if (existing != null) {
            // 复用同一个 AdvertisingSet，尽量保留系统分配的 BLE 地址。
            val reused = runCatching {
                existing.enableAdvertising(true, durationTenths(), 0)
            }.onFailure { error ->
                server.log("❌ 复用 AdvertisingSet 异常：${error.message ?: error.javaClass.simpleName}")
            }.isSuccess
            if (reused) return true
            stop()
        }
        return createSet()
    }

    override fun pause() {
        val existing = advertisingSet ?: return
        runCatching {
            existing.enableAdvertising(false, 0, 0)
        }.onFailure { error ->
            server.log("❌ 暂停 AdvertisingSet 异常：${error.message ?: error.javaClass.simpleName}")
            stop()
        }
    }

    override fun stop() {
        if (stopping) return
        stopping = true
        val activeCallback = callback
        callback = null
        advertisingSet = null
        if (activeCallback != null) {
            runCatching { advertiser.stopAdvertisingSet(activeCallback) }
                .onFailure { error ->
                    server.log("❌ 释放 AdvertisingSet 异常：${error.message ?: error.javaClass.simpleName}")
                }
        }
    }

    private fun createSet(): Boolean {
        stopping = false
        val parameters = runCatching { buildParameters() }.getOrElse { error ->
            server.log("❌ 广播参数异常：${error.message ?: error.javaClass.simpleName}")
            return false
        }
        val newCallback = createCallback()
        callback = newCallback
        return runCatching {
            advertiser.startAdvertisingSet(
                parameters,
                AdvertisingDataFactory.data(profile),
                AdvertisingDataFactory.scanResponse(),
                null,
                null,
                durationTenths(),
                0,
                newCallback,
            )
        }.onFailure { error ->
            callback = null
            server.log("❌ AdvertisingSet 启动异常：${error.message ?: error.javaClass.simpleName}")
        }.isSuccess
    }

    private fun createCallback(): AdvertisingSetCallback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(
            advertisingSet: AdvertisingSet?,
            txPower: Int,
            status: Int,
        ) {
            if (status != AdvertisingSetCallback.ADVERTISE_SUCCESS) {
                clearFailedSet()
                if (!server.onAdvertisingSetStartFailed(sessionId, status)) stop()
                return
            }
            if (advertisingSet == null) {
                clearFailedSet()
                if (!server.onAdvertisingSetStartFailed(
                        sessionId,
                        AdvertisingSetCallback.ADVERTISE_FAILED_INTERNAL_ERROR,
                    )
                ) {
                    stop()
                }
                return
            }
            this@AndroidAdvertisingSetSession.advertisingSet = advertisingSet
            if (!server.onAdvertisingSetStarted(sessionId, reused = false)) stop()
        }

        override fun onAdvertisingEnabled(
            advertisingSet: AdvertisingSet?,
            enabled: Boolean,
            status: Int,
        ) {
            if (enabled) {
                if (status != AdvertisingSetCallback.ADVERTISE_SUCCESS) {
                    if (!server.onAdvertisingSetStartFailed(sessionId, status)) stop()
                    return
                }
                if (!server.onAdvertisingSetStarted(sessionId, reused = true)) stop()
            } else if (status == AdvertisingSetCallback.ADVERTISE_SUCCESS) {
                server.onAdvertisingSetDisabled(sessionId)
            }
        }

        override fun onAdvertisingSetStopped(advertisingSet: AdvertisingSet?) {
            if (stopping || this@AndroidAdvertisingSetSession.advertisingSet !== advertisingSet) return
            this@AndroidAdvertisingSetSession.advertisingSet = null
            callback = null
            server.onAdvertisingSetStopped(this@AndroidAdvertisingSetSession)
        }
    }

    private fun clearFailedSet() {
        callback = null
        advertisingSet = null
    }

    private fun buildParameters(): AdvertisingSetParameters {
        val builder = AdvertisingSetParameters.Builder()
            .setLegacyMode(true)
            .setConnectable(policy.connectable)
            .setScannable(true)
            .setInterval(
                when (policy.mode) {
                    "lowPower" -> AdvertisingSetParameters.INTERVAL_HIGH
                    "lowLatency" -> AdvertisingSetParameters.INTERVAL_LOW
                    else -> AdvertisingSetParameters.INTERVAL_MEDIUM
                },
            )
            .setTxPowerLevel(
                when (policy.txPower) {
                    "ultraLow" -> AdvertisingSetParameters.TX_POWER_ULTRA_LOW
                    "low" -> AdvertisingSetParameters.TX_POWER_LOW
                    "medium" -> AdvertisingSetParameters.TX_POWER_MEDIUM
                    else -> AdvertisingSetParameters.TX_POWER_HIGH
                },
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            builder.setDiscoverable(true)
        }
        return builder.build()
    }

    private fun durationTenths(): Int =
        if (policy.timeoutMs > 0) maxOf(1, policy.timeoutMs / 10) else 0
}
