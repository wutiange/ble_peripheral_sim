package com.bleperipheral.sim.core.notification

import android.annotation.SuppressLint
import android.bluetooth.BluetoothStatusCodes
import android.os.Build
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.bleperipheral.sim.core.BlePeripheralServer
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.NOTIFICATION_ACK_TIMEOUT_MS
import com.bleperipheral.sim.core.NotificationFrameQueue

internal fun BlePeripheralServer.enqueueNotification(
    characteristicUuid: UUID,
    packets: List<ByteArray>,
    confirm: Boolean,
    logMessage: String?,
): Boolean {
    if (subscriptions[characteristicUuid]?.get() != true) {
        logMessage?.let { log("$it（未订阅）") }
        return false
    }
    if (notificationBlocked) return false
    val result = notificationQueue.enqueue(characteristicUuid, packets, confirm)
    if (result.droppedFrames > 0) {
        log("⚠️ GATT 通知队列已满，丢弃 ${result.droppedFrames} 个旧帧")
    }
    if (!result.accepted) {
        log("❌ GATT 通知队列已满，丢弃当前帧")
        return false
    }
    logMessage?.let(::log)
    drainNotifications()
    return true
}

internal fun BlePeripheralServer.drainNotifications() {
    if (notificationInFlight || notificationBlocked) return
    val packet = notificationQueue.peekPacket() ?: return
    if (subscriptions[packet.characteristicUuid]?.get() != true) {
        notificationQueue.markPacketSent(success = true)
        drainNotifications()
        return
    }
    val sent = sendNotificationPacket(packet)
    if (!sent) {
        notificationBlocked = true
        notificationQueue.clear()
        reportError("GATT 通知发送失败，已暂停当前连接的通知")
        return
    }
    notificationInFlight = true
    scheduleNotificationTimeout()
}

@SuppressLint("MissingPermission")
private fun BlePeripheralServer.sendNotificationPacket(
    packet: NotificationFrameQueue.QueuedPacket,
): Boolean {
    val server = gattServer ?: return false
    val characteristic = characteristicObjects[packet.characteristicUuid] ?: return false
    val device = connectedDevice ?: return false
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            server.notifyCharacteristicChanged(
                device,
                characteristic,
                packet.confirm,
                packet.value,
            ) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.value = packet.value
            @Suppress("DEPRECATION")
            server.notifyCharacteristicChanged(device, characteristic, packet.confirm)
        }
    }.getOrDefault(false)
}

private fun BlePeripheralServer.scheduleNotificationTimeout() {
    cancelNotificationTimeout()
    val serverGeneration = gattServerGeneration
    notificationTimeoutJob = scope.launch {
        delay(NOTIFICATION_ACK_TIMEOUT_MS)
        if (!isCurrentGattServer(serverGeneration) || !notificationInFlight) return@launch
        notificationInFlight = false
        notificationBlocked = true
        notificationQueue.clear()
        reportError("GATT 通知确认超时，已暂停当前连接的通知")
    }
}

internal fun BlePeripheralServer.cancelNotificationTimeout() {
    notificationTimeoutJob?.cancel()
    notificationTimeoutJob = null
}

internal fun BlePeripheralServer.notificationsClear() {
    notificationInFlight = false
    notificationBlocked = false
    notificationQueue.clear()
    cancelNotificationTimeout()
}

