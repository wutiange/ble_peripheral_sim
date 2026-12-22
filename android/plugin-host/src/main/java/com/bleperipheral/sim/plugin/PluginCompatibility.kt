package com.bleperipheral.sim.plugin

/** Result of checking a plugin against the plugin-core version bundled by the WebUI. */
data class PluginCompatibilityResult(
    val compatible: Boolean,
    val message: String? = null,
)

/**
 * Plugin compatibility is determined by the plugin-core version used to build the plugin.
 * The WebUI accepts versions between the configured minimum and its current bundled version.
 */
object PluginCompatibilityPolicy {

    fun evaluate(
        pluginCoreVersion: String?,
        minimumSupportedVersion: String,
        currentVersion: String,
    ): PluginCompatibilityResult {
        val minimum = requireVersion(minimumSupportedVersion, "最低 plugin-core 版本")
        val current = requireVersion(currentVersion, "当前 plugin-core 版本")
        require(minimum <= current) {
            "最低 plugin-core 版本 $minimumSupportedVersion 高于当前版本 $currentVersion"
        }
        if (pluginCoreVersion.isNullOrBlank()) {
            return PluginCompatibilityResult(
                compatible = false,
                message = "插件未声明 plugin-core 版本，请重新打包插件",
            )
        }
        val plugin = parseVersion(pluginCoreVersion)
            ?: return PluginCompatibilityResult(
                compatible = false,
                message = "插件 plugin-core 版本无效：$pluginCoreVersion",
            )
        return when {
            plugin < minimum -> PluginCompatibilityResult(
                compatible = false,
                message = "插件依赖 plugin-core $pluginCoreVersion，最低要求为 $minimumSupportedVersion",
            )
            plugin > current -> PluginCompatibilityResult(
                compatible = false,
                message = "插件依赖 plugin-core $pluginCoreVersion，当前 WebUI 仅支持到 $currentVersion",
            )
            else -> PluginCompatibilityResult(compatible = true)
        }
    }

    private fun requireVersion(value: String, label: String): Version =
        parseVersion(value) ?: error("$label 不是有效版本：$value")

    private fun parseVersion(value: String): Version? {
        val match = VERSION_PATTERN.matchEntire(value.trim()) ?: return null
        val prerelease = match.groupValues[4]
            .takeIf(String::isNotEmpty)
            ?.split('.')
            ?.filter(String::isNotEmpty)
            ?.takeIf(List<String>::isNotEmpty)
        return Version(
            major = match.groupValues[1].toInt(),
            minor = match.groupValues[2].toInt(),
            patch = match.groupValues[3].toInt(),
            prerelease = prerelease,
        )
    }

    private data class Version(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val prerelease: List<String>?,
    ) : Comparable<Version> {
        override fun compareTo(other: Version): Int {
            compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
                .takeIf { it != 0 }
                ?.let { return it }
            return comparePrerelease(prerelease, other.prerelease)
        }
    }

    private fun comparePrerelease(left: List<String>?, right: List<String>?): Int {
        if (left == null && right == null) return 0
        if (left == null) return 1
        if (right == null) return -1
        for (index in 0 until minOf(left.size, right.size)) {
            val a = left[index]
            val b = right[index]
            if (a == b) continue
            val aNumber = a.toIntOrNull()
            val bNumber = b.toIntOrNull()
            return when {
                aNumber != null && bNumber != null -> aNumber.compareTo(bNumber)
                aNumber != null -> -1
                bNumber != null -> 1
                else -> a.compareTo(b)
            }.takeIf { it != 0 } ?: continue
        }
        return left.size.compareTo(right.size)
    }

    private val VERSION_PATTERN = Regex(
        """^[vV]?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$""",
    )
}
