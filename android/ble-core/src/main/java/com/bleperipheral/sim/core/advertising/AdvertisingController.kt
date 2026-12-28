package com.bleperipheral.sim.core.advertising

import android.annotation.SuppressLint
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.os.Build
import androidx.annotation.RequiresApi
import com.bleperipheral.sim.core.AdvertisingPolicySpec
import com.bleperipheral.sim.core.BlePeripheralServer
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.ADVERTISING_START_TIMEOUT_MS
import com.bleperipheral.sim.core.gatt.GattProfileSpec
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
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        beginAdvertisingSet(sessionId, bluetoothAdvertiser, profile)
    } else {
        beginLegacyAdvertising(sessionId, bluetoothAdvertiser, profile)
    }
}

@RequiresApi(Build.VERSION_CODES.O)
private fun BlePeripheralServer.beginAdvertisingSet(
    sessionId: Long,
    bluetoothAdvertiser: BluetoothLeAdvertiser,
    profile: GattProfileSpec,
) {
    val previousSession = advertisingSetSession
    val session = if (previousSession?.hasSet == true) {
        previousSession
    } else {
        previousSession?.stop()
        val created = runCatching {
            createAdvertisingSetSession(
                server = this,
                sessionId = sessionId,
                advertiser = bluetoothAdvertiser,
                policy = advertisingPolicy,
                profile = profile,
            )
        }.getOrElse { error ->
            log("❌ 创建 AdvertisingSet 失败：${error.message ?: error.javaClass.simpleName}")
            abortSession("广播启动异常")
            return
        }
        advertisingSetSession = created
        created
    }

    advertisingStartPending = true
    val started = runCatching { session.start() }
        .onFailure { error ->
            log("❌ AdvertisingSet 启动异常：${error.message ?: error.javaClass.simpleName}")
        }
        .getOrDefault(false)
    if (!started) {
        advertisingStartPending = false
        stopAdvertisingInternal()
        abortSession("广播启动异常")
        return
    }
    scheduleAdvertisingStartTimeout(sessionId)
}

private fun BlePeripheralServer.beginLegacyAdvertising(
    sessionId: Long,
    bluetoothAdvertiser: BluetoothLeAdvertiser,
    profile: GattProfileSpec,
) {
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

internal fun BlePeripheralServer.onAdvertisingSetStarted(
    sessionId: Long,
    reused: Boolean,
): Boolean {
    if (!isActiveSession(sessionId)) return false
    scope.launch {
        if (!finishAdvertisingStart(sessionId)) return@launch
        update { it.copy(advertising = true) }
        val definition = activeDefinition
        if (reused) {
            log(
                "外设已恢复广播：id=${definition?.id} name=${definition?.deviceName}（复用 AdvertisingSet）",
            )
        } else {
            log(
                "外设已启动：id=${definition?.id} name=${definition?.deviceName}",
            )
        }
    }
    return true
}

internal fun BlePeripheralServer.onAdvertisingSetStartFailed(
    sessionId: Long,
    status: Int,
): Boolean {
    if (!isActiveSession(sessionId)) return false
    scope.launch {
        abortSession("广播启动失败：${AdvertisingDataFactory.failureReason(status)}")
    }
    return true
}

internal fun BlePeripheralServer.onAdvertisingSetDisabled(sessionId: Long) {
    if (!isActiveSession(sessionId) || advertisingStartPending) return
    if (state.advertising) update { it.copy(advertising = false) }
}

internal fun BlePeripheralServer.onAdvertisingSetStopped(session: AdvertisingSetSession) {
    if (advertisingSetSession !== session) return
    advertisingSetSession = null
    advertiser = null
    if (isActiveSession(activeSessionId) && state.advertising) {
        update { it.copy(advertising = false) }
    }
}

internal fun BlePeripheralServer.restartAdvertisingAfterDisconnect() {
    if (!running ||
        !advertisingRequested ||
        (!advertisingPolicy.restartOnDisconnect && !advertisingExplicitlyRequested)
    ) return
    advertisingRestartJob?.cancel()
    pauseAdvertising()
    if (state.advertising) update { it.copy(advertising = false) }
    val sessionId = activeSessionId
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
    pauseAdvertising()
    if (state.advertising) update { it.copy(advertising = false) }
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
    advertisingRestartJob?.cancel()
    advertisingRestartJob = null
    pauseAdvertising()
    if (state.advertising) update { it.copy(advertising = false) }
}

private fun BlePeripheralServer.resetAdvertising() {
    advertisingRestartJob?.cancel()
    advertisingRestartJob = null
    stopAdvertisingInternal()
    if (state.advertising) update { it.copy(advertising = false) }
}

// 实验性复用：暂停时保留 AdvertisingSet，下次广播通过 enableAdvertising(true) 恢复。
private fun BlePeripheralServer.pauseAdvertising() {
    advertisingStartPending = false
    advertisingStartTimeoutJob?.cancel()
    advertisingStartTimeoutJob = null
    val session = advertisingSetSession
    if (session != null && session.hasSet) {
        session.pause()
        if (!session.hasSet) advertisingSetSession = null
    } else {
        stopAdvertisingInternal()
    }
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
    val session = advertisingSetSession
    advertisingSetSession = null
    if (session != null) {
        runCatching { session.stop() }
            .onFailure { log("❌ 释放 AdvertisingSet 异常：${it.message}") }
    } else {
        val callback = activeAdvertiseCallback
        activeAdvertiseCallback = null
        if (callback != null) {
            runCatching { advertiser?.stopAdvertising(callback) }
                .onFailure { log("❌ stopAdvertising 异常：${it.message}") }
        }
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
