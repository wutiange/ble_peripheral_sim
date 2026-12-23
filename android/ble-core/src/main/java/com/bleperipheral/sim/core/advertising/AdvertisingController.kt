package com.bleperipheral.sim.core.advertising

import android.annotation.SuppressLint
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import com.bleperipheral.sim.core.AdvertisingPolicySpec
import com.bleperipheral.sim.core.BlePeripheralServer
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.ADVERTISING_RESTART_DELAY_MS
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.ADVERTISING_START_TIMEOUT_MS
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun BlePeripheralServer.beginAdvertising(sessionId: Long) {
    if (!canBeginAdvertising(sessionId)) return
    val profile = activeProfile ?: return
    val bluetoothAdvertiser = runCatching { adapter?.bluetoothLeAdvertiser }.getOrNull()
    if (bluetoothAdvertiser == null) {
        abortSession("该机型不支持 BLE 广播")
        return
    }

    advertiser = bluetoothAdvertiser
    advertisingStartPending = true
    val callback = createAdvertiseCallback(sessionId)
    activeAdvertiseCallback = callback
    val started = runCatching {
        bluetoothAdvertiser.startAdvertising(
            AdvertisingDataFactory.settings(advertisingPolicy),
            AdvertisingDataFactory.data(profile),
            AdvertisingDataFactory.scanResponse(),
            callback,
        )
    }.onFailure { error ->
        log("❌ 广播启动异常：${error.message ?: error.javaClass.simpleName}")
    }.isSuccess
    if (!started) {
        advertisingStartPending = false
        activeAdvertiseCallback = null
        abortSession("广播启动异常")
        return
    }
    scheduleAdvertisingStartTimeout(sessionId)
}

private fun BlePeripheralServer.createAdvertiseCallback(sessionId: Long): AdvertiseCallback =
    object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            scope.launch {
                if (!finishAdvertisingStart(sessionId)) return@launch
                update { it.copy(advertising = true) }
                val definition = activeDefinition
                log(
                    "外设已启动：id=${definition?.id} name=${definition?.deviceName}",
                )
            }
        }

        override fun onStartFailure(errorCode: Int) {
            scope.launch {
                if (!finishAdvertisingStart(sessionId)) return@launch
                abortSession("广播启动失败：${AdvertisingDataFactory.failureReason(errorCode)}")
            }
        }
    }

internal fun BlePeripheralServer.restartAdvertisingAfterDisconnect() {
    if (!running ||
        !advertisingRequested ||
        (!advertisingPolicy.restartOnDisconnect && !advertisingExplicitlyRequested)
    ) return
    resetAdvertising()
    val sessionId = activeSessionId
    advertisingRestartJob?.cancel()
    advertisingRestartJob = scope.launch {
        delay(advertisingPolicy.restartDelayMs)
        if (canBeginAdvertising(sessionId)) {
            log("central 断开，重新开始广播")
            beginAdvertising(sessionId)
        }
    }
}

/** Start advertising for the currently activated plugin. */
@SuppressLint("MissingPermission")
internal fun BlePeripheralServer.startAdvertisingRequest(): Boolean {
    if (!running || activeProfile == null) return false
    advertisingRequested = true
    advertisingExplicitlyRequested = true
    startAdvertisingIfReady()
    return true
}

/** Stop advertising without deactivating the plugin. */
@SuppressLint("MissingPermission")
internal fun BlePeripheralServer.stopAdvertisingRequest(): Boolean {
    advertisingRequested = false
    advertisingExplicitlyRequested = false
    resetAdvertising()
    return true
}

internal fun BlePeripheralServer.applyAdvertisingPolicyRequest(policy: AdvertisingPolicySpec): Boolean {
    if (!running) return false
    advertisingPolicy = policy
    advertisingRequested = policy.startOnActivate
    advertisingExplicitlyRequested = false
    resetAdvertising()
    startAdvertisingIfReady()
    return true
}

internal fun BlePeripheralServer.suspendAdvertising() {
    resetAdvertising()
}

private fun BlePeripheralServer.resetAdvertising() {
    advertisingRestartJob?.cancel()
    advertisingRestartJob = null
    stopAdvertisingInternal()
    if (state.advertising) update { it.copy(advertising = false) }
}

private fun BlePeripheralServer.canBeginAdvertising(sessionId: Long): Boolean =
    advertisingRequested &&
        isActiveSession(sessionId) &&
        gattTableReady &&
        connectedDevice == null &&
        !advertisingStartPending &&
        !state.advertising

private fun BlePeripheralServer.startAdvertisingIfReady() {
    if (canBeginAdvertising(activeSessionId)) beginAdvertising(activeSessionId)
}

private fun BlePeripheralServer.finishAdvertisingStart(sessionId: Long): Boolean {
    if (!isActiveSession(sessionId) || !advertisingStartPending) return false
    advertisingStartPending = false
    advertisingStartTimeoutJob?.cancel()
    advertisingStartTimeoutJob = null
    return true
}

@SuppressLint("MissingPermission")
internal fun BlePeripheralServer.stopAdvertisingInternal() {
    advertisingStartPending = false
    advertisingStartTimeoutJob?.cancel()
    advertisingStartTimeoutJob = null
    val callback = activeAdvertiseCallback
    activeAdvertiseCallback = null
    if (callback != null) {
        runCatching { advertiser?.stopAdvertising(callback) }
            .onFailure { log("❌ stopAdvertising 异常：${it.message}") }
    }
    advertiser = null
}

private fun BlePeripheralServer.scheduleAdvertisingStartTimeout(sessionId: Long) {
    advertisingStartTimeoutJob?.cancel()
    advertisingStartTimeoutJob = scope.launch {
        delay(ADVERTISING_START_TIMEOUT_MS)
        if (isActiveSession(sessionId) && advertisingStartPending) {
            abortSession("广播启动确认超时")
        }
    }
}
