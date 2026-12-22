package com.bleperipheral.sim.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GattTablePolicyTest {

    @Test
    fun `相同外设 Profile 且服务完整时复用 GATT 表`() {
        assertTrue(shouldReuse())
    }

    @Test
    fun `外设 Profile 变化时重建 GATT 表`() {
        assertFalse(shouldReuse(builtProfileHash = "old", requestedProfileHash = "new"))
    }

    @Test
    fun `外设 Service 缺失时重建 GATT 表`() {
        assertFalse(shouldReuse(servicesPresent = false))
    }

    @Test
    fun `注册中或强制重建时禁止复用`() {
        assertFalse(shouldReuse(registrationPending = true))
        assertFalse(shouldReuse(forceRebuild = true))
    }

    @Test
    fun `server 或表未就绪时禁止复用`() {
        assertFalse(shouldReuse(serverAvailable = false))
        assertFalse(shouldReuse(tableReady = false))
    }

    private fun shouldReuse(
        serverAvailable: Boolean = true,
        tableReady: Boolean = true,
        registrationPending: Boolean = false,
        forceRebuild: Boolean = false,
        builtProfileHash: String? = "profile",
        requestedProfileHash: String = "profile",
        servicesPresent: Boolean = true,
    ): Boolean = GattTablePolicy.shouldReuse(
        serverAvailable = serverAvailable,
        tableReady = tableReady,
        registrationPending = registrationPending,
        forceRebuild = forceRebuild,
        builtProfileHash = builtProfileHash,
        requestedProfileHash = requestedProfileHash,
        servicesPresent = servicesPresent,
    )
}
