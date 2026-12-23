package com.bleperipheral.sim.plugin

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

data class PluginConfigFieldSpec(
    val key: String,
    val type: String,
    val label: String,
    val defaultValue: String,
)

data class PluginRuntimeSpec(
    val apiVersion: Int,
    val pluginCoreVersion: String,
    val entry: String,
) {
    companion object {
        const val FORMAT_WEB = "web"
    }
}

data class PluginManifest(
    val schemaVersion: Int,
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val icon: String?,
    val runtime: PluginRuntimeSpec,
    val configFields: List<PluginConfigFieldSpec>,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("schemaVersion", schemaVersion)
        .put("id", id)
        .put("name", name)
        .put("version", version)
        .put("description", description)
        .apply { icon?.let { put("icon", it) } }
        .put(
            "runtime",
            JSONObject()
                .put("format", PluginRuntimeSpec.FORMAT_WEB)
                .put("apiVersion", runtime.apiVersion)
                .put("pluginCoreVersion", runtime.pluginCoreVersion)
                .put("entry", runtime.entry),
        )
        .put(
            "configFields",
            JSONArray().apply {
                configFields.forEach { field ->
                    put(
                        JSONObject()
                            .put("key", field.key)
                            .put("type", field.type)
                            .put("label", field.label)
                            .put("default", field.defaultValue),
                    )
                }
            },
        )

    companion object {
        fun parse(json: JSONObject): PluginManifest {
            val runtimeJson = json.optJSONObject("runtime")
                ?: throw IllegalArgumentException("plugin.json 缺少 runtime")
            val format = runtimeJson.optString("format").lowercase()
            require(format == PluginRuntimeSpec.FORMAT_WEB) {
                "仅支持 web 插件，当前格式：$format"
            }
            val apiVersion = runtimeJson.optInt("apiVersion", -1)
            require(apiVersion > 0) { "runtime.apiVersion 必须大于 0" }
            val pluginCoreVersion = runtimeJson.optString("pluginCoreVersion").trim()
            val entry = runtimeJson.optString("entry")
            require(entry.isNotBlank()) { "runtime.entry 不能为空" }
            require(PluginPaths.isSafeRelativePath(entry)) {
                "runtime.entry 必须是安全的相对路径"
            }

            val configJson = json.optJSONArray("configFields") ?: JSONArray()
            val fields = List(configJson.length()) { index ->
                val field = configJson.optJSONObject(index)
                    ?: throw IllegalArgumentException("configFields[$index] 必须是对象")
                val key = field.optString("key")
                require(key.isNotBlank()) { "configFields[$index].key 不能为空" }
                PluginConfigFieldSpec(
                    key = key,
                    type = field.optString("type", "text"),
                    label = field.optString("label", key),
                    defaultValue = field.optString("default"),
                )
            }

            val id = json.optString("id")
            require(id.isNotBlank()) { "plugin.json 缺少 id" }
            require(PluginPaths.isSafeDirectoryName(id)) { "plugin.json id 包含不安全字符" }
            val icon = json.optString("icon").trim().takeIf(String::isNotEmpty)
            require(icon == null || PluginPaths.isSafeRelativePath(icon)) {
                "plugin.json icon 必须是安全的相对路径"
            }

            return PluginManifest(
                schemaVersion = json.optInt("schemaVersion", 1),
                id = id,
                name = json.optString("name").ifBlank { id },
                version = json.optString("version"),
                description = json.optString("description"),
                icon = icon,
                runtime = PluginRuntimeSpec(
                    apiVersion = apiVersion,
                    pluginCoreVersion = pluginCoreVersion,
                    entry = entry,
                ),
                configFields = fields,
            )
        }
    }
}

data class InstalledPlugin(
    val manifest: PluginManifest,
    val directory: File,
    val profileFile: File,
) {
    val id: String get() = manifest.id
    val webRoot: File get() = File(directory, WEB_ROOT)

    companion object {
        const val WEB_ROOT = PluginPackageContract.WEB_ROOT
    }
}

object PluginPaths {
    private val SAFE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")

    fun isSafeDirectoryName(value: String): Boolean = SAFE_NAME.matches(value)

    fun safeDirectoryName(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "plugin" }

    fun isSafeRelativePath(value: String): Boolean =
        value.isNotBlank() &&
            '\\' !in value &&
            !value.startsWith('/') &&
            value.split('/').none { it.isBlank() || it == "." || it == ".." }
}
