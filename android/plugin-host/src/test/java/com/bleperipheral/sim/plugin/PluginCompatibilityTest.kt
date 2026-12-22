package com.bleperipheral.sim.plugin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginCompatibilityTest {

    @Test
    fun `accepts plugin-core versions in the supported range`() {
        assertTrue(evaluate("0.1.0").compatible)
    }

    @Test
    fun `rejects plugins below the minimum plugin-core version`() {
        val result = evaluate("0.0.9")

        assertFalse(result.compatible)
        assertTrue(result.message.orEmpty().contains("最低要求"))
    }

    @Test
    fun `rejects plugins built for a newer plugin-core`() {
        val result = evaluate("0.2.0")

        assertFalse(result.compatible)
        assertTrue(result.message.orEmpty().contains("仅支持到"))
    }

    @Test
    fun `rejects missing or invalid plugin-core versions`() {
        assertFalse(evaluate(null).compatible)
        assertFalse(evaluate("not-a-version").compatible)
    }

    @Test
    fun `treats prerelease as lower than the matching release`() {
        assertFalse(evaluate("0.1.0-beta.1").compatible)
        assertFalse(evaluate("0.1.1-beta.1").compatible)
    }

    private fun evaluate(pluginCoreVersion: String?): PluginCompatibilityResult =
        PluginCompatibilityPolicy.evaluate(
            pluginCoreVersion = pluginCoreVersion,
            minimumSupportedVersion = "0.1.0",
            currentVersion = "0.1.0",
        )
}
