package com.bleperipheral.sim

import android.content.Context
import com.bleperipheral.sim.core.AdvertisingPolicySpec
import com.bleperipheral.sim.core.BlePeripheralServer
import com.bleperipheral.sim.core.PeripheralState
import com.bleperipheral.sim.core.RemotePeripheralDefinition
import com.bleperipheral.sim.core.RemotePeripheralDefinitionParser
import com.bleperipheral.sim.core.decodeHexOrNull
import com.bleperipheral.sim.plugin.InstalledPlugin
import com.bleperipheral.sim.plugin.PluginCompatibilityPolicy
import com.bleperipheral.sim.plugin.PluginPackageInstaller
import com.bleperipheral.sim.webui.WebUiServer
import com.bleperipheral.sim.webui.errorResponse
import com.bleperipheral.sim.webui.successResponse
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Application-level coordinator between the web control plane, plugin host and BLE core. */
class ControlCoordinator(
    context: Context,
    private val server: BlePeripheralServer,
    private val installer: PluginPackageInstaller,
    private val webUiVersion: String,
    private val pluginCoreVersion: String,
    private val minimumPluginCoreVersion: String,
    private val onStateChanged: (PeripheralState) -> Unit,
    private val log: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val uploadManager = PluginUploadManager(appContext.cacheDir)

    @Volatile
    private var lastBleState = PeripheralState()

    @Volatile
    private var activePluginId: String? = null

    @Volatile
    private var activeDefinition: RemotePeripheralDefinition? = null

    @Volatile
    private var activeProfileJson: JSONObject? = null

    @Volatile
    private var restartingActivePeripheral = false

    private val peripheralRestartMutex = Mutex()

    private var webServer: WebUiServer? = null

    fun attachWebServer(webServer: WebUiServer) {
        this.webServer = webServer
        webServer.onSessionCountChanged = {
            publishState()
        }
        webServer.onSessionClosed = { sessionId ->
            uploadManager.discard(sessionId)
        }
        publishState()
    }

    fun onBleState(state: PeripheralState) {
        lastBleState = state
        if (!state.running && activePluginId != null && !restartingActivePeripheral) {
            clearActivePlugin()
            publishPlugins()
        }
        publishState()
    }

    fun publishState() {
        val state = currentState()
        onStateChanged(state)
        webServer?.broadcast(
            JSONObject()
                .put("type", "event")
                .put("event", "state_changed")
                .put("state", stateJson(state)),
        )
    }

    private fun publishPlugins() {
        webServer?.broadcast(
            JSONObject()
                .put("type", "event")
                .put("event", "plugins_changed")
                .put("plugins", installedPluginsJson()),
        )
    }

    suspend fun handleTextMessage(
        sessionId: String,
        message: JSONObject,
    ): JSONObject {
        val type = message.optString("type")
        val requestId = message.optString("requestId")
        return when (type) {
            "heartbeat" -> successResponse(requestId)
            "get_state" -> successResponse(requestId).put("state", stateJson(currentState()))
            "list_plugins" -> withContext(Dispatchers.IO) {
                successResponse(requestId).put("plugins", installedPluginsJson())
            }

            "plugin_begin" -> beginUpload(sessionId, message, requestId)
            "plugin_commit" -> commitUpload(sessionId, message, requestId)
            "activate_plugin", "start_plugin" -> activatePlugin(message, requestId)
            "deactivate_plugin", "stop_plugin" -> deactivatePlugin(message, requestId)
            "get_active_profile" -> getActiveProfile(requestId)
            "reconfigure_peripheral" -> reconfigurePeripheral(message, requestId)
            "delete_plugin" -> deletePlugin(message, requestId)
            "start_advertising" -> setAdvertisingEnabled(requestId, true)
            "stop_advertising" -> setAdvertisingEnabled(requestId, false)
            "apply_advertising_policy" -> applyAdvertisingPolicy(message, requestId)
            "stop_peripheral" -> stopPeripheral(requestId)

            "notify" -> notifyFromWeb(message, requestId)
            "set_characteristic_value" -> setValueFromWeb(message, requestId)
            "disconnect" -> withContext(Dispatchers.Main.immediate) {
                successResponse(requestId).put("ok", server.disconnectCurrent())
            }

            else -> errorResponse(requestId, "unsupported command: $type")
        }
    }

    fun handleBinaryMessage(sessionId: String, data: ByteArray) {
        uploadManager.append(sessionId, data)?.let(log)
    }

    private fun beginUpload(
        sessionId: String,
        message: JSONObject,
        requestId: String,
    ): JSONObject {
        return when (val result = uploadManager.begin(
            sessionId = sessionId,
            uploadId = message.optString("uploadId"),
            size = message.optLong("size", -1L),
            fileName = message.optString("fileName"),
        )) {
            is PluginUploadBeginResult.Started -> successResponse(requestId)
                .put("uploadId", result.uploadId)
            is PluginUploadBeginResult.Rejected -> errorResponse(requestId, result.message)
        }
    }

    private suspend fun commitUpload(
        sessionId: String,
        message: JSONObject,
        requestId: String,
    ): JSONObject = withContext(Dispatchers.IO) {
        val commit = uploadManager.takeForCommit(
            sessionId = sessionId,
            requestedUploadId = message.optString("uploadId"),
            requestedSize = message.optLong("size", -1L),
            expectedSha256 = message.optString("sha256").takeIf(String::isNotBlank),
        )
        val packageFile = when (commit) {
            is PluginUploadCommitResult.Rejected -> {
                return@withContext errorResponse(requestId, commit.message)
            }
            is PluginUploadCommitResult.Ready -> commit.file
        }
        try {
            val installed = installer.install(packageFile)
            val replacedActive = activePluginId == installed.id
            if (replacedActive) {
                withContext(Dispatchers.Main.immediate) { server.stop() }
                clearActivePlugin()
            }
            publishPlugins()
            publishState()
            successResponse(requestId)
                .put(
                    "plugin",
                    pluginJson(installed),
                )
                .put("plugins", installedPluginsJson())
        } catch (error: Throwable) {
            errorResponse(requestId, error.message ?: error.javaClass.simpleName)
        } finally {
            packageFile.delete()
        }
    }

    private suspend fun activatePlugin(
        message: JSONObject,
        requestId: String,
    ): JSONObject = withContext(Dispatchers.IO) {
        val pluginId = message.optString("pluginId")
        if (pluginId.isBlank()) return@withContext errorResponse(requestId, "缺少 pluginId")
        val installed = installer.findInstalled(pluginId)
            ?: return@withContext errorResponse(requestId, "插件未安装：$pluginId")
        val compatibility = compatibilityOf(installed)
        if (!compatibility.compatible) {
            return@withContext errorResponse(
                requestId,
                compatibility.message ?: "插件与当前 WebUI 不兼容",
            )
        }
        val profileJson = normalizedProfileJson(
            JSONObject(installed.profileFile.readText(Charsets.UTF_8)),
            installed,
        )
        val definition = runCatching {
            RemotePeripheralDefinitionParser.parse(profileJson)
        }.getOrElse { error ->
            return@withContext errorResponse(
                requestId,
                "插件 Profile 无效：${error.message ?: error.javaClass.simpleName}",
            )
        }

        peripheralRestartMutex.withLock {
            restartingActivePeripheral = true
            try {
                val started = restartPeripheral(definition)
                if (!started) {
                    clearActivePlugin()
                    publishPlugins()
                    return@withLock errorResponse(
                        requestId,
                        currentState().lastError ?: "BLE 外设激活失败",
                    )
                }

                activePluginId = pluginId
                activeDefinition = definition
                activeProfileJson = profileJson.copyJson()
                log("插件已激活：$pluginId")
                publishPlugins()
                successResponse(requestId).put("plugins", installedPluginsJson())
            } finally {
                restartingActivePeripheral = false
            }
        }
    }

    private suspend fun deactivatePlugin(
        message: JSONObject,
        requestId: String,
    ): JSONObject = withContext(Dispatchers.IO) {
        val pluginId = message.optString("pluginId")
        if (pluginId.isBlank()) return@withContext errorResponse(requestId, "缺少 pluginId")
        val activeId = activePluginId
        if (activeId == null) {
            return@withContext successResponse(requestId)
                .put("plugins", installedPluginsJson())
                .put("state", stateJson(currentState()))
        }
        if (activeId != pluginId) {
            return@withContext errorResponse(requestId, "插件未激活：$pluginId")
        }

        withContext(Dispatchers.Main.immediate) {
            server.stop()
        }
        clearActivePlugin()
        log("插件已停用：$pluginId")
        publishPlugins()
        successResponse(requestId)
            .put("plugins", installedPluginsJson())
            .put("state", stateJson(currentState()))
    }

    private suspend fun getActiveProfile(requestId: String): JSONObject = withContext(Dispatchers.IO) {
        val pluginId = activePluginId
            ?: return@withContext errorResponse(requestId, "当前没有已激活插件")
        val profile = activeProfileJson
            ?: return@withContext errorResponse(requestId, "当前插件没有可用 Profile")
        successResponse(requestId)
            .put("pluginId", pluginId)
            .put("profile", profile.copyJson())
    }

    private suspend fun reconfigurePeripheral(
        message: JSONObject,
        requestId: String,
    ): JSONObject = withContext(Dispatchers.IO) {
        val requestedProfile = message.optJSONObject("profile")
            ?: return@withContext errorResponse(requestId, "缺少 profile")
        val pluginId = activePluginId
            ?: return@withContext errorResponse(requestId, "当前没有已激活插件")
        val installed = installer.findInstalled(pluginId)
            ?: return@withContext errorResponse(requestId, "插件未安装：$pluginId")
        val profileJson = normalizedProfileJson(requestedProfile, installed)
        val nextDefinition = runCatching {
            RemotePeripheralDefinitionParser.parse(profileJson)
        }.getOrElse { error ->
            return@withContext errorResponse(
                requestId,
                "动态 Profile 无效：${error.message ?: error.javaClass.simpleName}",
            )
        }

        peripheralRestartMutex.withLock {
            if (activePluginId != pluginId) {
                return@withLock errorResponse(requestId, "插件状态已变化，请重新获取 Profile")
            }
            val previousDefinition = activeDefinition
                ?: return@withLock errorResponse(requestId, "当前插件没有可回滚的 Profile")

            restartingActivePeripheral = true
            try {
                val started = restartPeripheral(nextDefinition)
                if (!started) {
                    val nextError = currentState().lastError ?: "动态 Profile 启动失败"
                    val rolledBack = restartPeripheral(previousDefinition)
                    if (!rolledBack) clearActivePlugin()
                    publishPlugins()
                    publishState()
                    val rollbackMessage = if (rolledBack) {
                        "已恢复原 Profile"
                    } else {
                        val rollbackError = currentState().lastError ?: "未知错误"
                        "恢复原 Profile 也失败：$rollbackError"
                    }
                    return@withLock errorResponse(requestId, "$nextError；$rollbackMessage")
                }

                activeDefinition = nextDefinition
                activeProfileJson = profileJson.copyJson()
                log("插件 Profile 已动态重启：$pluginId")
                publishState()
                successResponse(requestId)
                    .put("pluginId", pluginId)
                    .put("profile", profileJson.copyJson())
                    .put("plugins", installedPluginsJson())
            } finally {
                restartingActivePeripheral = false
            }
        }
    }

    private suspend fun restartPeripheral(definition: RemotePeripheralDefinition): Boolean =
        runCatching {
            withContext(Dispatchers.Main.immediate) {
                if (currentState().running && !server.stopForProfileRestart()) return@withContext false
                server.start(definition)
            }
        }.getOrElse { error ->
            log("重启外设失败：${error.message ?: error.javaClass.simpleName}")
            false
        }

    private suspend fun setAdvertisingEnabled(
        requestId: String,
        enabled: Boolean,
    ): JSONObject = withContext(Dispatchers.Main.immediate) {
        val accepted = if (enabled) server.startAdvertising() else server.stopAdvertising()
        successResponse(requestId)
            .put("ok", accepted)
            .put("state", stateJson(currentState()))
    }

    private suspend fun applyAdvertisingPolicy(
        message: JSONObject,
        requestId: String,
    ): JSONObject = withContext(Dispatchers.Main.immediate) {
        val policyJson = message.optJSONObject("policy")
            ?: return@withContext errorResponse(requestId, "缺少 advertising policy")
        val policy = runCatching { AdvertisingPolicySpec.fromJson(policyJson) }
            .getOrElse { error ->
                return@withContext errorResponse(
                    requestId,
                    error.message ?: "无效的 advertising policy",
                )
            }
        val accepted = server.applyAdvertisingPolicy(policy)
        successResponse(requestId)
            .put("ok", accepted)
            .put("state", stateJson(currentState()))
    }

    private suspend fun stopPeripheral(requestId: String): JSONObject = withContext(Dispatchers.IO) {
        withContext(Dispatchers.Main.immediate) {
            server.stop()
        }
        clearActivePlugin()
        publishPlugins()
        successResponse(requestId)
            .put("state", stateJson(currentState()))
            .put("plugins", installedPluginsJson())
    }

    private suspend fun deletePlugin(
        message: JSONObject,
        requestId: String,
    ): JSONObject = withContext(Dispatchers.IO) {
        val pluginId = message.optString("pluginId")
        if (pluginId.isBlank()) return@withContext errorResponse(requestId, "缺少 pluginId")
        val deleted = runCatching { installer.delete(pluginId) }
            .getOrElse { error ->
                return@withContext errorResponse(requestId, error.message ?: "删除插件失败")
            }
        if (!deleted) return@withContext errorResponse(requestId, "插件不存在：$pluginId")
        if (activePluginId == pluginId) {
            withContext(Dispatchers.Main.immediate) { server.stop() }
            clearActivePlugin()
        }
        log("插件已删除：$pluginId")
        publishPlugins()
        successResponse(requestId).put("plugins", installedPluginsJson())
    }

    private suspend fun notifyFromWeb(
        message: JSONObject,
        requestId: String,
    ): JSONObject = withContext(Dispatchers.Main.immediate) {
        val characteristicUuid = message.optString("characteristicUuid").toUuidOrNull()
            ?: return@withContext errorResponse(requestId, "characteristicUuid 无效")
        val packets = message.optJSONArray("packetsHex")?.toHexPackets()
            ?: message.optString("valueHex").takeIf(String::isNotBlank)
                ?.decodeHexOrNull()?.let(::listOf)
            ?: return@withContext errorResponse(requestId, "缺少 packetsHex/valueHex")
        if (packets.isEmpty() || packets.any(ByteArray::isEmpty)) {
            return@withContext errorResponse(requestId, "通知数据不能为空")
        }
        val accepted = server.notify(
            characteristicUuid,
            packets,
            message.optBoolean("confirm", false),
        )
        successResponse(requestId).put("ok", accepted)
    }

    private suspend fun setValueFromWeb(
        message: JSONObject,
        requestId: String,
    ): JSONObject = withContext(Dispatchers.Main.immediate) {
        val characteristicUuid = message.optString("characteristicUuid").toUuidOrNull()
            ?: return@withContext errorResponse(requestId, "characteristicUuid 无效")
        val value = message.optString("valueHex").decodeHexOrNull()
            ?: return@withContext errorResponse(requestId, "valueHex 无效")
        successResponse(requestId).put("ok", server.setCharacteristicValue(characteristicUuid, value))
    }

    private fun installedPluginsJson(): JSONArray = JSONArray().apply {
        installer.listInstalled()
            .sortedBy { it.manifest.name.lowercase() }
            .forEach { installed ->
                put(pluginJson(installed))
            }
    }

    private fun pluginJson(installed: InstalledPlugin): JSONObject {
        val compatibility = compatibilityOf(installed)
        return installed.manifest.toJson()
            .put("active", installed.id == activePluginId)
            .put("compatible", compatibility.compatible)
            .put("compatibilityError", compatibility.message ?: JSONObject.NULL)
    }

    private fun compatibilityOf(installed: InstalledPlugin) =
        PluginCompatibilityPolicy.evaluate(
            pluginCoreVersion = installed.manifest.runtime.pluginCoreVersion,
            minimumSupportedVersion = minimumPluginCoreVersion,
            currentVersion = pluginCoreVersion,
        )

    private fun normalizedProfileJson(
        profile: JSONObject,
        installed: InstalledPlugin,
    ): JSONObject = JSONObject(profile.toString()).apply {
        put("id", installed.id)
        put("name", installed.manifest.name)
        put("version", installed.manifest.version)
    }

    private fun clearActivePlugin() {
        activePluginId = null
        activeDefinition = null
        activeProfileJson = null
    }

    private fun JSONObject.copyJson(): JSONObject = JSONObject(toString())

    private fun currentState(): PeripheralState =
        lastBleState.copy(
            webUiUrl = webServer?.accessUrl(),
            webUiLocalUrl = webServer?.localAccessUrl(),
            webUiSessionCount = webServer?.sessionCount ?: 0,
        )

    private fun stateJson(state: PeripheralState): JSONObject = JSONObject()
        .put("running", state.running)
        .put("advertising", state.advertising)
        .put("connectedAddress", state.connectedAddress ?: JSONObject.NULL)
        .put("connectedBonded", state.connectedBonded)
        .put("mtu", state.mtu)
        .put("subscribedCharacteristics", state.subscribedCharacteristics)
        .put("gattTableReady", state.gattTableReady)
        .put("peripheralId", state.peripheralId)
        .put("peripheralName", state.peripheralName)
        .put("peripheralVersion", state.peripheralVersion)
        .put("webUiVersion", webUiVersion)
        .put("pluginCoreVersion", pluginCoreVersion)
        .put("minimumPluginCoreVersion", minimumPluginCoreVersion)
        .put("framesSent", state.framesSent)
        .put("framesReceived", state.framesReceived)
        .put("lastError", state.lastError ?: JSONObject.NULL)
        .put("webUiUrl", state.webUiUrl ?: JSONObject.NULL)
        .put("webUiSessionCount", state.webUiSessionCount)

    private fun String.toUuidOrNull(): UUID? =
        takeIf(String::isNotBlank)?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private fun JSONArray.toHexPackets(): List<ByteArray>? {
        val packets = mutableListOf<ByteArray>()
        for (index in 0 until length()) {
            packets += optString(index).decodeHexOrNull() ?: return null
        }
        return packets
    }

}
