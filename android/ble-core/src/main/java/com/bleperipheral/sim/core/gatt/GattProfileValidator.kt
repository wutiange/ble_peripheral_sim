package com.bleperipheral.sim.core.gatt

import android.bluetooth.BluetoothGattCharacteristic
import java.security.MessageDigest

/** Validates a client-provided GATT profile before it reaches the Android BLE stack. */
object GattProfileValidator {

    fun validate(profile: GattProfileSpec): List<String> = buildList {
        if (profile.services.isEmpty()) add("外设未定义 GATT Service")

        val serviceIds = mutableSetOf<java.util.UUID>()
        val characteristicIds = mutableSetOf<java.util.UUID>()
        profile.services.forEach { service ->
            if (!serviceIds.add(service.uuid)) add("Service UUID 重复：${service.uuid}")
            if (service.characteristics.isEmpty()) {
                add("Service ${service.uuid} 没有 Characteristic")
            }
            service.characteristics.forEach { characteristic ->
                if (!characteristicIds.add(characteristic.uuid)) {
                    add("Characteristic UUID 必须在整个 Profile 中唯一：${characteristic.uuid}")
                }
                if (characteristic.properties == 0) {
                    add("Characteristic ${characteristic.uuid} 未声明属性")
                }
                if (characteristic.permissions == 0) {
                    add("Characteristic ${characteristic.uuid} 未声明权限")
                }
                val supportsRead = characteristic.properties and
                    BluetoothGattCharacteristic.PROPERTY_READ != 0
                if (supportsRead && characteristic.initialValue?.isNotEmpty() != true) {
                    add("Read Characteristic ${characteristic.uuid} 需要 valueHex")
                }
                val supportsNotify = characteristic.properties and (
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                        BluetoothGattCharacteristic.PROPERTY_INDICATE
                    ) != 0
                val hasCccd = characteristic.descriptors.any { it.uuid == GattUuids.CCCD }
                if (supportsNotify && !hasCccd) {
                    add("Notify/Indicate Characteristic ${characteristic.uuid} 缺少 CCCD")
                }
                if (characteristic.descriptors.map { it.uuid }.distinct().size !=
                    characteristic.descriptors.size
                ) {
                    add("Characteristic ${characteristic.uuid} 存在重复 Descriptor UUID")
                }
                characteristic.descriptors.forEach { descriptor ->
                    if (descriptor.permissions == 0) {
                        add(
                            "Descriptor ${characteristic.uuid}/${descriptor.uuid} 未声明权限",
                        )
                    }
                    if (descriptor.uuid == GattUuids.CCCD &&
                        descriptor.initialValue.isNotEmpty() &&
                        descriptor.initialValue.size != 2
                    ) {
                        add("CCCD ${characteristic.uuid} 初始值必须为空或 2 字节")
                    }
                }
            }
        }
    }

    fun tableHash(peripheralId: String, profile: GattProfileSpec): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun update(value: String) {
            digest.update(value.toByteArray(Charsets.UTF_8))
            digest.update(0)
        }
        fun update(bytes: ByteArray) {
            digest.update(bytes)
            digest.update(0)
        }

        update(peripheralId)
        profile.services.forEach { service ->
            update(service.uuid.toString())
            update(service.type.toString())
            service.characteristics.forEach { characteristic ->
                update(characteristic.uuid.toString())
                update(characteristic.properties.toString())
                update(characteristic.permissions.toString())
                characteristic.initialValue?.let(::update)
                characteristic.descriptors.forEach { descriptor ->
                    update(descriptor.uuid.toString())
                    update(descriptor.permissions.toString())
                    update(descriptor.initialValue)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
