package com.bleperipheral.sim.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePeripheralDefinitionValidatorTest {

    @Test
    fun `客户端下发的完整定义合法`() {
        assertTrue(RemotePeripheralDefinitionValidator.validate(TestProfiles.definition()).isEmpty())
    }

    @Test
    fun `广播名称由宿主校验`() {
        val empty = TestProfiles.definition(deviceName = "")
        val tooLong = TestProfiles.definition(deviceName = "P".repeat(30))

        assertTrue(RemotePeripheralDefinitionValidator.validate(empty).isNotEmpty())
        assertTrue(RemotePeripheralDefinitionValidator.validate(tooLong).isNotEmpty())
    }

    @Test
    fun `规范化外设元数据`() {
        val normalized = RemotePeripheralDefinitionValidator.normalized(
            TestProfiles.definition(
                id = " test.peripheral ",
                deviceName = " TestPeripheral ",
            ),
        )

        assertEquals("test.peripheral", normalized.id)
        assertEquals("TestPeripheral", normalized.deviceName)
    }
}
