package com.bleperipheral.sim.core

import com.bleperipheral.sim.core.gatt.GattProfileValidator

/** Validates host-level constraints and the client-provided GATT profile. */
object RemotePeripheralDefinitionValidator {

    const val MAX_LOCAL_NAME_BYTES = 29

    fun validate(definition: RemotePeripheralDefinition): List<String> = buildList {
        val normalized = normalized(definition)
        if (normalized.id.isBlank()) add("外设 ID 不能为空")
        validateDeviceName(normalized.deviceName)?.let(::add)
        validateAdvertisingPolicy(normalized.advertisingPolicy).forEach(::add)
        addAll(GattProfileValidator.validate(normalized.profile))
    }

    fun normalized(definition: RemotePeripheralDefinition): RemotePeripheralDefinition =
        definition.copy(
            id = definition.id.trim(),
            name = definition.name.trim(),
            version = definition.version.trim(),
            deviceName = definition.deviceName.trim(),
        )

    private fun validateAdvertisingPolicy(policy: AdvertisingPolicySpec): List<String> = buildList {
        if (policy.preset !in setOf("idle", "none")) add("不支持的广告策略 preset：${policy.preset}")
        if (policy.restartDelayMs < 0) add("广告重启延迟不能为负数")
        if (policy.timeoutMs < 0) add("广告超时不能为负数")
        if (policy.mode !in setOf("lowPower", "balanced", "lowLatency")) {
            add("不支持的广告模式：${policy.mode}")
        }
        if (policy.txPower !in setOf("ultraLow", "low", "medium", "high")) {
            add("不支持的发射功率：${policy.txPower}")
        }
    }

    private fun validateDeviceName(deviceName: String): String? {
        if (deviceName.isEmpty()) return "广播名称不能为空"
        if (deviceName.any { it.isControlCharacter() }) return "广播名称不能包含控制字符"
        val byteLength = deviceName.toByteArray(Charsets.UTF_8).size
        if (byteLength > MAX_LOCAL_NAME_BYTES) {
            return "广播名称超过 scan response 上限（最多 $MAX_LOCAL_NAME_BYTES 字节）"
        }
        return null
    }

    private fun Char.isControlCharacter(): Boolean = code < 0x20 || code == 0x7F
}
