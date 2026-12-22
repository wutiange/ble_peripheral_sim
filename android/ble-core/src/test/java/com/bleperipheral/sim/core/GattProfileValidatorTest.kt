package com.bleperipheral.sim.core

import com.bleperipheral.sim.core.gatt.GattProfileValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GattProfileValidatorTest {

    private val profile = TestProfiles.profile()

    @Test
    fun `客户端 Profile 合法`() {
        assertTrue(GattProfileValidator.validate(profile).isEmpty())
    }

    @Test
    fun `广告配置变化不导致 GATT 表 Hash 变化`() {
        val original = GattProfileValidator.tableHash("peripheral", profile)
        val changedAdvertisement = profile.copy(
            advertisement = profile.advertisement.copy(
                manufacturerData = byteArrayOf(9, 8, 7),
            ),
        )

        assertEquals(original, GattProfileValidator.tableHash("peripheral", changedAdvertisement))
    }

    @Test
    fun `外设或服务定义变化会改变 GATT 表 Hash`() {
        val original = GattProfileValidator.tableHash("peripheral-a", profile)

        assertNotEquals(original, GattProfileValidator.tableHash("peripheral-b", profile))
    }

    @Test
    fun `静态读特征必须提供初始值`() {
        val invalid = profile.copy(
            services = profile.services.map { service ->
                service.copy(
                    characteristics = service.characteristics.map { characteristic ->
                        if (characteristic.uuid == TestProfiles.READ_UUID) {
                            characteristic.copy(initialValue = null)
                        } else {
                            characteristic
                        }
                    },
                )
            },
        )

        assertTrue(GattProfileValidator.validate(invalid).isNotEmpty())
    }
}
