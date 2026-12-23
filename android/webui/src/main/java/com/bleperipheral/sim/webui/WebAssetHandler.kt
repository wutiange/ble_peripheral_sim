package com.bleperipheral.sim.webui

import android.content.Context
import com.bleperipheral.sim.plugin.PluginPackageContract
import com.bleperipheral.sim.plugin.PluginPaths
import java.io.File
import org.json.JSONObject

internal data class AssetResponse(
    val body: ByteArray,
    val contentType: String,
)

/** Resolves bundled WebUI and installed-plugin assets without owning socket lifecycle. */
internal class WebAssetHandler(
    context: Context,
    pluginsRoot: File,
) {
    private val appContext = context.applicationContext
    private val pluginsRoot = pluginsRoot.canonicalFile

    fun isProtectedDocument(path: String): Boolean {
        if (!path.startsWith("/$PLUGINS_ROUTE/")) return false
        if (path.endsWith("/")) return true
        val segments = path.removePrefix("/").split('/')
        if (segments.size < 2 || !PluginPaths.isSafeDirectoryName(segments[1])) return false
        return segments.size == 2 || segments.last().endsWith(".html", ignoreCase = true)
    }

    fun resolve(path: String): AssetResponse? =
        if (path.startsWith("/$PLUGINS_ROUTE/")) {
            resolvePluginAsset(path)
        } else {
            resolveStaticAsset(path)
        }

    private fun resolveStaticAsset(path: String): AssetResponse? {
        val relativePath = when (path) {
            "/", "/index.html" -> "index.html"
            else -> path.removePrefix("/").takeIf(PluginPaths::isSafeRelativePath)
        } ?: return null

        val candidates = listOf(relativePath, "$WEB_DIST_ROOT/$relativePath")
        val assetBytes = candidates.firstNotNullOfOrNull { candidate ->
            runCatching {
                appContext.assets.open(candidate).use { it.readBytes() }
            }.getOrNull()
        } ?: return null
        return AssetResponse(assetBytes, contentTypeFor(relativePath))
    }

    private fun resolvePluginAsset(path: String): AssetResponse? {
        val segments = path.removePrefix("/").split('/')
        if (segments.size < 2 || segments[0] != PLUGINS_ROUTE) return null
        val pluginId = segments[1].takeIf(PluginPaths::isSafeDirectoryName) ?: return null

        val pluginDir = File(pluginsRoot, pluginId).canonicalFile
        if (!pluginDir.toPath().startsWith(pluginsRoot.toPath()) || !pluginDir.isDirectory) {
            return null
        }
        val webRoot = File(pluginDir, PluginPackageContract.WEB_ROOT).canonicalFile
        if (!webRoot.toPath().startsWith(pluginDir.toPath()) || !webRoot.isDirectory) {
            return null
        }

        val requested = segments.drop(2).filter(String::isNotBlank).joinToString("/")
        val relativePath = if (requested.isBlank()) pluginEntryPath(pluginDir) else requested
        if (relativePath == null || !PluginPaths.isSafeRelativePath(relativePath)) return null
        val file = File(webRoot, relativePath).canonicalFile
        if (!file.toPath().startsWith(webRoot.toPath()) || !file.isFile) return null
        return AssetResponse(file.readBytes(), contentTypeFor(relativePath))
    }

    private fun pluginEntryPath(pluginDir: File): String? = runCatching {
        val manifest = JSONObject(
            File(pluginDir, PluginPackageContract.MANIFEST_FILE).readText(Charsets.UTF_8),
        )
        manifest
            .getJSONObject("runtime")
            .optString("entry")
            .takeIf(PluginPaths::isSafeRelativePath)
    }.getOrNull()

    private fun contentTypeFor(path: String): String =
        when (path.substringAfterLast('.', "").lowercase()) {
            "html" -> "text/html; charset=utf-8"
            "js", "mjs" -> "application/javascript; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "json", "map" -> "application/json; charset=utf-8"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "ico" -> "image/x-icon"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            else -> "application/octet-stream"
        }

    private companion object {
        const val PLUGINS_ROUTE = "plugins"
        const val WEB_DIST_ROOT = "web/dist"
    }
}
