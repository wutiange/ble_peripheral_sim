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
import com.bleperipheral.sim.webui.WebSocketSession
import com.bleperipheral.sim.webui.WebUiServer
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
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
    private val uploads = ConcurrentHashMap<String, UploadState>()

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
            uploads.remove(sessionId)?.delete()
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
        session: WebSocketSession,
        message: JSONObject,
    ): JSONObject {
        val type = message.optString("type")
        val requestId = message.optString("requestId")
        return when (type) {
            "heartbeat" -> response(requestId)
            "get_state" -> response(requestId).put("state", stateJson(currentState()))
            "list_plugins" -> withContext(Dispatchers.IO) {
                response(requestId).put("plugins", installedPluginsJson())
            }

            "plugin_begin" -> beginUpload(session, message, requestId)
            "plugin_commit" -> commitUpload(session, message, requestId)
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
                response(requestId).put("ok", server.disconnectCurrent())
            }

            else -> errorResponse(requestId, "unsupported command: $type")
        }
    }

    fun handleBinaryMessage(session: WebSocketSession, data: ByteArray) {
        val upload = uploads[session.id]
        if (upload == null) {
            log("收到未关联上传的二进制帧：${data.size}B")
            return
        }
        if (!upload.append(data)) {
            log("插件上传失败：${upload.error ?: "写入失败"}")
        }
    }

    private fun beginUpload(
        session: WebSocketSession,
        message: JSONObject,
        requestId: String,
    ): JSONObject {
        val expectedSize = message.optLong("size", -1L)
        if (expectedSize <= 0 || expectedSize > MAX_PLUGIN_PACKAGE_BYTES) {
            return errorResponse(requestId, "插件包大小不合法")
        }
        if (!message.optString("fileName").endsWith(".zip", ignoreCase = true)) {
            return errorResponse(requestId, "请选择 .zip 插件包")
        }
        val uploadId = message.optString("uploadId").ifBlank { UUID.randomUUID().toString() }
        uploads.remove(session.id)?.delete()
        val file = File.createTempFile("plugin-", ".zip", appContext.cacheDir)
        uploads[session.id] = UploadState(
            uploadId = uploadId,
            file = file,
            expectedSize = expectedSize,
        )
        return response(requestId).put("uploadId", uploadId)
    }

    private suspend fun commitUpload(
        session: WebSocketSession,
        message: JSONObject,
        requestId: String,
    ): JSONObject = withContext(Dispatchers.IO) {
        val upload = uploads.remove(session.id)
            ?: return@withContext errorResponse(requestId, "没有进行中的插件上传")
        try {
            upload.error?.let { return@withContext errorResponse(requestId, it) }
            if (upload.bytesReceived != upload.expectedSize) {
                return@withContext errorResponse(requestId, "插件包上传不完整")
            }
            val expectedHash = message.optString("sha256").takeIf(String::isNotBlank)
            if (expectedHash != null && upload.file.sha256() != expectedHash.lowercase()) {
                return@withContext errorResponse(requestId, "插件包 SHA-256 不匹配")
            }
            val installed = installer.install(upload.file)
            val replacedActive = activePluginId == installed.id
            if (replacedActive) {
                withContext(Dispatchers.Main.immediate) { server.stop() }
                clearActivePlugin()
            }
            publishPlugins()
            publishState()
            response(requestId)
                .put(
                    "plugin",
                    pluginJson(installed),
                )
                .put("plugins", installedPluginsJson())
        } catch (error: Throwable) {
            errorResponse(requestId, error.message ?: error.javaClass.simpleName)
        } finally {
            upload.delete()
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
                response(requestId).put("plugins", installedPluginsJson())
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
            return@withContext response(requestId)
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
        response(requestId)
            .put("plugins", installedPluginsJson())
            .put("state", stateJson(currentState()))
    }

    private suspend fun getActiveProfile(requestId: String): JSONObject = withContext(Dispatchers.IO) {
        val pluginId = activePluginId
            ?: return@withContext errorResponse(requestId, "当前没有已激活插件")
        val profile = activeProfileJson
            ?: return@withContext errorResponse(requestId, "当前插件没有可用 Profile")
        response(requestId)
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
                response(requestId)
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
        response(requestId)
            .put("ok", accepted)
            .put("state", stateJson(currentState()))
    }

    private suspend fun applyAdvertisingPolicy(
        message: JSONObject,
        requestId: String,
    ): JSONObject = withContext(Dispatchers.Main.immediate) {
        val policyJson = message.optJSONObject("policy")
            ?: return@withContext errorResponse(requestId, "缺少 advertising policy")
        val policy = when (policyJson.optString("preset", "none").lowercase()) {
            "idle" -> AdvertisingPolicySpec(
                preset = "idle",
                startOnActivate = true,
                stopOnConnect = true,
                restartOnDisconnect = true,
                restartDelayMs = policyJson.optLong("restartDelayMs", 500L),
                connectable = true,
                mode = "balanced",
                txPower = "high",
                timeoutMs = 0,
            )
            "none" -> AdvertisingPolicySpec()
            else -> return@withContext errorResponse(requestId, "暂不支持自定义 advertising policy")
        }
        val accepted = server.applyAdvertisingPolicy(policy)
        response(requestId)
            .put("ok", accepted)
            .put("state", stateJson(currentState()))
    }

    private suspend fun stopPeripheral(requestId: String): JSONObject = withContext(Dispatchers.IO) {
        withContext(Dispatchers.Main.immediate) {
            server.stop()
        }
        clearActivePlugin()
        publishPlugins()
        response(requestId)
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
        response(requestId).put("plugins", installedPluginsJson())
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
        response(requestId).put("ok", accepted)
    }

    private suspend fun setValueFromWeb(
        message: JSONObject,
        requestId: String,
    ): JSONObject = withContext(Dispatchers.Main.immediate) {
        val characteristicUuid = message.optString("characteristicUuid").toUuidOrNull()
            ?: return@withContext errorResponse(requestId, "characteristicUuid 无效")
        val value = message.optString("valueHex").decodeHexOrNull()
            ?: return@withContext errorResponse(requestId, "valueHex 无效")
        response(requestId).put("ok", server.setCharacteristicValue(characteristicUuid, value))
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

    private fun response(requestId: String): JSONObject = JSONObject()
        .put("type", "response")
        .put("requestId", requestId)
        .put("ok", true)

    private fun errorResponse(requestId: String, message: String): JSONObject = response(requestId)
        .put("ok", false)
        .put("error", message)

    private fun String.toUuidOrNull(): UUID? =
        takeIf(String::isNotBlank)?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private fun JSONArray.toHexPackets(): List<ByteArray>? {
        val packets = mutableListOf<ByteArray>()
        for (index in 0 until length()) {
            packets += optString(index).decodeHexOrNull() ?: return null
        }
        return packets
    }

    private fun File.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private class UploadState(
        val uploadId: String,
        val file: File,
        val expectedSize: Long,
    ) {
        var bytesReceived: Long = 0
            private set
        var error: String? = null
            private set

        @Synchronized
        fun append(data: ByteArray): Boolean {
            if (error != null) return false
            if (bytesReceived + data.size > expectedSize) {
                error = "上传数据超过声明大小"
                return false
            }
            return runCatching {
                FileOutputStream(file, true).use { it.write(data) }
                bytesReceived += data.size
                true
            }.getOrElse { throwable ->
                error = throwable.message ?: "写入插件包失败"
                false
            }
        }

        fun delete() {
            runCatching { file.delete() }
        }
    }

    private companion object {
        const val MAX_PLUGIN_PACKAGE_BYTES = 32L * 1024 * 1024
    }
}
