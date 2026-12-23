package com.bleperipheral.sim.core.gatt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.util.Log
import com.bleperipheral.sim.core.BlePeripheralServer
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.CCCD_ENABLE_MASK
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.CCCD_INDICATE_BIT
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.CCCD_LENGTH
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.CCCD_NOTIFY_BIT
import com.bleperipheral.sim.core.BlePeripheralServer.Companion.MIN_ATT_MTU
import com.bleperipheral.sim.core.BlePeripheralServer.DescriptorKey
import com.bleperipheral.sim.core.notification.cancelNotificationTimeout
import com.bleperipheral.sim.core.notification.drainNotifications
import kotlinx.coroutines.launch

@SuppressLint("MissingPermission")
internal fun BlePeripheralServer.createGattServerCallback(
    serverGeneration: Long,
): BluetoothGattServerCallback = object : BluetoothGattServerCallback() {

        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            scope.launch {
                if (!isCurrentGattServer(serverGeneration) || !serviceAddPending) return@launch
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    abortSession("GATT 服务注册失败 uuid=${service.uuid} status=$status")
                    return@launch
                }
                log("GATT 服务添加完成 uuid=${service.uuid}")
                val server = gattServer
                if (server == null) {
                    abortSession("GATT server 已丢失")
                    return@launch
                }
                if (pendingServices.isNotEmpty()) {
                    if (!addNextPendingService(server)) {
                        abortSession("继续添加 GATT 服务失败")
                    } else {
                        scheduleServiceRegistrationTimeout()
                    }
                    return@launch
                }
                completeGattTableRegistration(server, serverGeneration)
            }
        }

        override fun onConnectionStateChange(
            device: BluetoothDevice,
            status: Int,
            newState: Int,
        ) {
            Log.i(
                "BlePeripheral",
                "connection state device=${deviceAddressOrUnknown(device)} " +
                    "status=$status newState=$newState",
            )
            scope.launch {
                if (!isCurrentGattServer(serverGeneration)) return@launch
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        if (running) {
                            handleConnected(device, status)
                            // Keep the GATT server connection registered so cancelConnection works.
                            gattServer?.connect(device, false)
                        } else {
                            cancelConnection(device)
                        }

                    }

                    BluetoothProfile.STATE_DISCONNECTED -> handleDisconnected(device, status)
                    BluetoothProfile.STATE_CONNECTING,
                    BluetoothProfile.STATE_DISCONNECTING,
                    -> log("central 连接状态变化：${deviceAddressOrUnknown(device)} state=$newState")
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            scope.launch {
                if (!isActiveGattRequest(serverGeneration) || !isCurrentDevice(device)) return@launch
                negotiatedMtu = mtu.coerceAtLeast(MIN_ATT_MTU)
                log("MTU 协商完成：$negotiatedMtu")
                update { it.copy(mtu = negotiatedMtu) }
                onGattEvent(
                    gattEvent("mtu_changed", device).put("mtu", negotiatedMtu),
                )
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (!isActiveGattRequest(serverGeneration)) return
            val spec = characteristicSpecs[characteristic.uuid]
            if (!isCurrentDevice(device) || spec == null) {
                sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset)
                return
            }

            val value = characteristicValues[characteristic.uuid]
                ?: spec.initialValue
                ?: ByteArray(0)
            sendCharacteristicValue(device, requestId, offset, characteristic.uuid, value)
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?,
        ) {
            if (!isActiveGattRequest(serverGeneration)) return
            if (value == null ||
                !isCurrentDevice(device) ||
                characteristicSpecs[characteristic.uuid] == null
            ) {
                sendResponseIfNeeded(
                    responseNeeded,
                    device,
                    requestId,
                    BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED,
                    offset,
                )
                return
            }

            if (preparedWrite) {
                val appended = appendPreparedWrite(device, characteristic.uuid, offset, value)
                if (!appended) clearPreparedWrite(device, characteristic.uuid)
                sendResponseIfNeeded(
                    responseNeeded,
                    device,
                    requestId,
                    if (appended) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE,
                    offset,
                )
                return
            }
            if (offset != 0) {
                sendResponseIfNeeded(
                    responseNeeded,
                    device,
                    requestId,
                    BluetoothGatt.GATT_INVALID_OFFSET,
                    offset,
                )
                return
            }

            scope.launch {
                if (!isActiveRequestFor(serverGeneration, device)) return@launch
                val accepted = acceptWrite(device, characteristic.uuid, value)
                sendResponseIfNeeded(
                    responseNeeded,
                    device,
                    requestId,
                    if (accepted) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE,
                    offset,
                )
            }
        }

        override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
            if (!isActiveGattRequest(serverGeneration)) return
            if (!isCurrentDevice(device)) {
                sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, 0)
                return
            }
            val writes = takePreparedWrites(device, execute)
            sendResponse(
                device,
                requestId,
                if (writes != null) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE,
                0,
            )
            if (writes != null) {
                scope.launch {
                    if (!isActiveRequestFor(serverGeneration, device)) return@launch
                    writes.forEach { (characteristicUuid, value) ->
                        acceptWrite(device, characteristicUuid, value)
                    }
                }
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?,
        ) {
            if (!isActiveGattRequest(serverGeneration)) return
            val characteristicUuid = descriptor.characteristic?.uuid
            val descriptorKey = characteristicUuid?.let {
                DescriptorKey(it, descriptor.uuid)
            }
            val descriptorSpec = descriptorKey?.let(descriptorSpecs::get)
            if (!isCurrentDevice(device) ||
                descriptorSpec == null ||
                preparedWrite ||
                offset != 0 ||
                value == null
            ) {
                sendResponseIfNeeded(
                    responseNeeded,
                    device,
                    requestId,
                    BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED,
                    offset,
                )
                return
            }

            if (descriptor.uuid == GattUuids.CCCD) {
                if (value.size < CCCD_LENGTH) {
                    sendResponseIfNeeded(
                        responseNeeded,
                        device,
                        requestId,
                        BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH,
                        offset,
                    )
                    return
                }
                val enabled = (value[0].toInt() and CCCD_ENABLE_MASK) != 0
                subscriptions[characteristicUuid]?.set(enabled)
                descriptorValues[descriptorKey] = value.copyOf()
                sendResponseIfNeeded(
                    responseNeeded,
                    device,
                    requestId,
                    BluetoothGatt.GATT_SUCCESS,
                    offset,
                )
                scope.launch {
                    if (!isActiveRequestFor(serverGeneration, device)) return@launch
                    log("CCCD ${characteristicUuid} ${if (enabled) "开启" else "关闭"}")
                    refreshSubscriptionState()
                    onGattEvent(
                        gattEvent("subscription_changed", device)
                            .put("characteristicUuid", characteristicUuid.toString())
                            .put("enabled", enabled),
                    )
                }
                return
            }

            descriptorValues[descriptorKey] = value.copyOf()
            sendResponseIfNeeded(
                responseNeeded,
                device,
                requestId,
                BluetoothGatt.GATT_SUCCESS,
                offset,
            )
            scope.launch {
                if (!isActiveRequestFor(serverGeneration, device)) return@launch
                onGattEvent(
                    gattEvent("descriptor_write", device)
                        .put("characteristicUuid", characteristicUuid.toString())
                        .put("descriptorUuid", descriptor.uuid.toString())
                        .put("valueHex", value.toHexString()),
                )
            }
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            descriptor: BluetoothGattDescriptor,
        ) {
            if (!isActiveGattRequest(serverGeneration)) return
            val characteristicUuid = descriptor.characteristic?.uuid
            val descriptorSpec = characteristicUuid?.let {
                descriptorSpecs[DescriptorKey(it, descriptor.uuid)]
            }
            if (!isCurrentDevice(device) || descriptorSpec == null) {
                sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset)
                return
            }
            val descriptorKey = DescriptorKey(characteristicUuid, descriptor.uuid)
            val value = if (descriptor.uuid == GattUuids.CCCD) {
                byteArrayOf(
                    if (subscriptions[characteristicUuid]?.get() == true) {
                        val indicate = characteristicSpecs[characteristicUuid]
                            ?.properties
                            ?.and(BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                        (if (indicate) CCCD_INDICATE_BIT else CCCD_NOTIFY_BIT).toByte()
                    } else {
                        0
                    },
                    0,
                )
            } else {
                descriptorValues[descriptorKey] ?: descriptorSpec.initialValue
            }
            if (offset < 0 || offset > value.size) {
                sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset)
                return
            }
            sendResponse(
                device,
                requestId,
                BluetoothGatt.GATT_SUCCESS,
                offset,
                value.copyOfRange(offset, value.size),
            )
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            scope.launch {
                if (!isCurrentGattServer(serverGeneration) || !isCurrentDevice(device)) return@launch
                if (!notificationInFlight) return@launch
                notificationInFlight = false
                cancelNotificationTimeout()
                val sentCharacteristic = notificationQueue.currentCharacteristicUuid()
                val result = notificationQueue.markPacketSent(status == BluetoothGatt.GATT_SUCCESS)
                if (result.completedFrame) {
                    update { it.copy(framesSent = it.framesSent + 1) }
                }
                if (result.discardedPackets > 0) {
                    log(
                        "❌ GATT 通知失败 status=$status，" +
                            "丢弃当前帧剩余 ${result.discardedPackets} 包",
                    )
                }
                val event = gattEvent("notification_sent", device)
                    .put("status", status)
                    .put("completedFrame", result.completedFrame)
                    .put("discardedPackets", result.discardedPackets)
                if (sentCharacteristic != null) {
                    event.put("characteristicUuid", sentCharacteristic.toString())
                }
                onGattEvent(event)
                drainNotifications()
            }
        }
    }

private fun BlePeripheralServer.isActiveRequestFor(
    serverGeneration: Long,
    device: BluetoothDevice,
): Boolean = isActiveGattRequest(serverGeneration) && isCurrentDevice(device)

private fun BlePeripheralServer.sendResponseIfNeeded(
    responseNeeded: Boolean,
    device: BluetoothDevice,
    requestId: Int,
    status: Int,
    offset: Int,
) {
    if (responseNeeded) sendResponse(device, requestId, status, offset)
}

