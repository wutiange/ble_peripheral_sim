package com.bleperipheral.sim.plugin

/** Shared limits, file names and directory rules for installable web-plugin packages. */
object PluginPackageContract {
    const val MANIFEST_FILE = "plugin.json"
    const val PROFILE_FILE = "profile.json"
    // Legacy documentation entries remain accepted for previously published packages.
    const val README_FILE = "README.md"
    const val README_EN_FILE = "README.en.md"
    const val CHECKSUM_FILE = "SHA256SUMS"
    const val WEB_ROOT = "web"

    const val MAX_PACKAGE_BYTES = 32L * 1024 * 1024
    const val MAX_EXTRACTED_BYTES = 64L * 1024 * 1024
    const val MAX_ENTRIES = 512
}
