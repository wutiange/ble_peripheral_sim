package com.bleperipheral.sim.core

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePeripheralDefinitionParserTest {

    @Test
    fun `解析客户端下发的广播和 GATT Profile`() {
        val definition = RemotePeripheralDefinitionParser.parse(JSONObject(PERIPHERAL_JSON))

        assertEquals("test.peripheral", definition.id)
        assertEquals("Test Peripheral", definition.name)
        assertEquals("TestPeripheral", definition.deviceName)
        assertEquals("none", definition.advertisingPolicy.preset)
        assertEquals(1, definition.profile.services.size)
        assertEquals(
            "12345678-1234-5678-1234-56789abcdef0",
            definition.profile.services.single().uuid.toString(),
        )
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            definition.profile.advertisement.manufacturerData,
        )
        val read = definition.profile.services.single().characteristics.first()
        assertArrayEquals("hello".toByteArray(), read.initialValue)
        assertTrue(
            definition.profile.services.single().characteristics.any {
                it.uuid.toString() == "12345678-1234-5678-1234-56789abcdef3"
            },
        )
    }

    @Test
    fun `解析空闲广播策略`() {
        val definition = RemotePeripheralDefinitionParser.parse(
            JSONObject(PERIPHERAL_JSON.replace(
                "\"deviceName\": \"TestPeripheral\"",
                "\"deviceName\": \"TestPeripheral\", " +
                    "\"advertisingPolicy\": { \"preset\": \" idle \", \"restartDelayMs\": 1200 }",
            )),
        )

        assertEquals("idle", definition.advertisingPolicy.preset)
        assertTrue(definition.advertisingPolicy.startOnActivate)
        assertTrue(definition.advertisingPolicy.stopOnConnect)
        assertTrue(definition.advertisingPolicy.restartOnDisconnect)
        assertEquals(1200L, definition.advertisingPolicy.restartDelayMs)
    }

    @Test
    fun `非法十六进制被拒绝`() {
        val invalid = PERIPHERAL_JSON.replace("010203", "0102ZZ")

        val error = runCatching {
            RemotePeripheralDefinitionParser.parse(JSONObject(invalid))
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun `宽松十六进制解析遇到非法输入返回 null`() {
        assertArrayEquals(byteArrayOf(1, 2), "0102".decodeHexOrNull())
        assertNull("0".decodeHexOrNull())
        assertNull("01ZZ".decodeHexOrNull())
    }

    @Test
    fun `拒绝需要远程读响应的特征`() {
        val profile = JSONObject(PERIPHERAL_JSON)
        val characteristic = profile.getJSONArray("services").getJSONObject(0)
            .getJSONArray("characteristics").getJSONObject(0)
        characteristic.put("remoteRead", true)

        val error = assertThrows(IllegalArgumentException::class.java) {
            RemotePeripheralDefinitionParser.parse(profile)
        }
        assertTrue(error.message.orEmpty().contains("remoteRead"))
    }

    private companion object {
        const val PERIPHERAL_JSON = """
        {
          "id": "test.peripheral",
          "name": "Test Peripheral",
          "version": "1.0.0",
          "deviceName": "TestPeripheral",
          "advertisement": {
            "serviceUuids": ["12345678-1234-5678-1234-56789abcdef0"],
            "manufacturerId": 4660,
            "manufacturerDataHex": "010203"
          },
          "services": [
            {
              "uuid": "12345678-1234-5678-1234-56789abcdef0",
              "type": 0,
              "characteristics": [
                {
                  "uuid": "12345678-1234-5678-1234-56789abcdef1",
                  "properties": 2,
                  "permissions": 1,
                  "valueHex": "68656C6C6F"
                },
                {
                  "uuid": "12345678-1234-5678-1234-56789abcdef2",
                  "properties": 12,
                  "permissions": 16
                },
                {
                  "uuid": "12345678-1234-5678-1234-56789abcdef3",
                  "properties": 16,
                  "permissions": 1,
                  "descriptors": [
                    {
                      "uuid": "00002902-0000-1000-8000-00805f9b34fb",
                      "permissions": 17,
                      "valueHex": "0000"
                    }
                  ]
                }
              ]
            }
          ]
        }
        """
    }
}
