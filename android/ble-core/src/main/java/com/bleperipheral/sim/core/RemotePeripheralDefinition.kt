package com.bleperipheral.sim.core

import com.bleperipheral.sim.core.gatt.AdvertisementSpec
import com.bleperipheral.sim.core.gatt.GattCharacteristicSpec
import com.bleperipheral.sim.core.gatt.GattDescriptorSpec
import com.bleperipheral.sim.core.gatt.GattProfileSpec
import com.bleperipheral.sim.core.gatt.GattServiceSpec
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Advertising behavior applied when the plugin is activated. */
data class AdvertisingPolicySpec(
    val preset: String = "none",
    val startOnActivate: Boolean = false,
    val stopOnConnect: Boolean = true,
    val restartOnDisconnect: Boolean = false,
    val restartDelayMs: Long = 500L,
    val connectable: Boolean = true,
    val mode: String = "balanced",
    val txPower: String = "high",
    val timeoutMs: Int = 0,
) {
    companion object {
        private const val DEFAULT_RESTART_DELAY_MS = 500L

        fun fromJson(json: JSONObject?): AdvertisingPolicySpec {
            if (json == null) return AdvertisingPolicySpec()
            return when (val preset = json.optString("preset", "none").trim().lowercase()) {
                "idle" -> AdvertisingPolicySpec(
                    preset = "idle",
                    startOnActivate = true,
                    stopOnConnect = true,
                    restartOnDisconnect = true,
                    restartDelayMs = json.optLong(
                        "restartDelayMs",
                        DEFAULT_RESTART_DELAY_MS,
                    ),
                    connectable = true,
                    mode = "balanced",
                    txPower = "high",
                    timeoutMs = 0,
                )
                "none" -> AdvertisingPolicySpec()
                else -> throw IllegalArgumentException("不支持的 advertisingPolicy.preset：$preset")
            }
        }
    }
}

/** Complete peripheral definition supplied by the remote control client. */
data class RemotePeripheralDefinition(
    val id: String,
    val name: String,
    val version: String,
    val deviceName: String,
    val advertisingPolicy: AdvertisingPolicySpec,
    val profile: GattProfileSpec,
)

object RemotePeripheralDefinitionParser {

    fun parse(json: JSONObject): RemotePeripheralDefinition {
        val id = json.requiredString("id")
        val deviceName = json.optString("deviceName")
            .ifBlank { json.optString("defaultDeviceName") }
            .trim()
        require(deviceName.isNotEmpty()) { "缺少 peripheral.deviceName" }

        val advertisementJson = json.optJSONObject("advertisement") ?: JSONObject()
        val advertisement = AdvertisementSpec(
            serviceUuids = advertisementJson.optJSONArray("serviceUuids")
                .uuidList("advertisement.serviceUuids"),
            manufacturerId = if (advertisementJson.has("manufacturerId")) {
                advertisementJson.getInt("manufacturerId").also {
                    require(it in 0..0xFFFF) { "advertisement.manufacturerId 必须在 0~65535" }
                }
            } else {
                null
            },
            manufacturerData = advertisementJson
                .optString("manufacturerDataHex")
                .decodeHex("advertisement.manufacturerDataHex"),
        )

        val servicesJson = json.optJSONArray("services")
            ?: throw IllegalArgumentException("缺少 peripheral.services")
        val services = List(servicesJson.length()) { serviceIndex ->
            val serviceJson = servicesJson.requiredObject(serviceIndex, "peripheral.services")
            val characteristicsJson = serviceJson.optJSONArray("characteristics")
                ?: throw IllegalArgumentException(
                    "缺少 services[$serviceIndex].characteristics",
                )
            GattServiceSpec(
                uuid = serviceJson.requiredUuid("uuid", "services[$serviceIndex]"),
                type = serviceJson.optInt("type", 0),
                characteristics = List(characteristicsJson.length()) { characteristicIndex ->
                    parseCharacteristic(
                        characteristicsJson.requiredObject(
                            characteristicIndex,
                            "services[$serviceIndex].characteristics",
                        ),
                        "services[$serviceIndex].characteristics[$characteristicIndex]",
                    )
                },
            )
        }

        return RemotePeripheralDefinition(
            id = id,
            name = json.optString("name").ifBlank { id },
            version = json.optString("version"),
            deviceName = deviceName,
            advertisingPolicy = AdvertisingPolicySpec.fromJson(
                json.optJSONObject("advertisingPolicy"),
            ),
            profile = GattProfileSpec(
                services = services,
                advertisement = advertisement,
            ),
        )
    }

    private fun parseCharacteristic(
        json: JSONObject,
        path: String,
    ): GattCharacteristicSpec {
        require(!json.optBoolean("remoteRead")) {
            "$path 不支持 remoteRead，请通过 valueHex 提供初始值"
        }
        val descriptorsJson = json.optJSONArray("descriptors")
        return GattCharacteristicSpec(
            uuid = json.requiredUuid("uuid", path),
            properties = json.requireInt("properties", path),
            permissions = json.requireInt("permissions", path),
            initialValue = if (json.has("valueHex")) {
                json.optString("valueHex").decodeHex("$path.valueHex")
            } else {
                null
            },
            descriptors = if (descriptorsJson == null) {
                emptyList()
            } else {
                List(descriptorsJson.length()) { descriptorIndex ->
                    val descriptorJson = descriptorsJson.requiredObject(
                        descriptorIndex,
                        "$path.descriptors",
                    )
                    val descriptorPath = "$path.descriptors[$descriptorIndex]"
                    GattDescriptorSpec(
                        uuid = descriptorJson.requiredUuid("uuid", descriptorPath),
                        permissions = descriptorJson.requireInt("permissions", descriptorPath),
                        initialValue = descriptorJson
                            .optString("valueHex")
                            .decodeHex("$descriptorPath.valueHex"),
                    )
                }
            },
        )
    }

    private fun JSONObject.requiredString(key: String): String =
        optString(key).takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("缺少 $key")

    private fun JSONObject.requiredUuid(key: String, path: String): UUID {
        val value = requiredString(key)
        return runCatching { UUID.fromString(value) }
            .getOrElse { throw IllegalArgumentException("$path.$key 不是合法 UUID：$value") }
    }

    private fun JSONObject.requireInt(key: String, path: String): Int {
        require(has(key)) { "缺少 $path.$key" }
        return getInt(key)
    }

    private fun JSONArray.requiredObject(index: Int, path: String): JSONObject =
        optJSONObject(index) ?: throw IllegalArgumentException("$path[$index] 必须是对象")

    private fun JSONArray?.uuidList(path: String): List<UUID> {
        if (this == null) return emptyList()
        return List(length()) { index ->
            val value = optString(index)
            runCatching { UUID.fromString(value) }
                .getOrElse { throw IllegalArgumentException("$path[$index] 不是合法 UUID：$value") }
        }
    }

    private fun String.decodeHex(path: String): ByteArray {
        if (isEmpty()) return ByteArray(0)
        require(length % 2 == 0) { "$path 必须是偶数长度十六进制" }
        return ByteArray(length / 2) { index ->
            val high = Character.digit(this[index * 2], 16)
            val low = Character.digit(this[index * 2 + 1], 16)
            require(high >= 0 && low >= 0) { "$path 包含非十六进制字符" }
            ((high shl 4) or low).toByte()
        }
    }
}

/** Hex is used on the control wire so payloads remain easy to inspect in logs. */
fun ByteArray.toHexString(): String = joinToString("") { "%02X".format(it) }

/** Returns null instead of throwing for values supplied in event responses. */
fun String.decodeHexOrNull(): ByteArray? {
    if (isEmpty()) return ByteArray(0)
    if (length % 2 != 0) return null
    return ByteArray(length / 2) { index ->
        val high = Character.digit(this[index * 2], 16)
        val low = Character.digit(this[index * 2 + 1], 16)
        if (high < 0 || low < 0) return null
        ((high shl 4) or low).toByte()
    }
}
