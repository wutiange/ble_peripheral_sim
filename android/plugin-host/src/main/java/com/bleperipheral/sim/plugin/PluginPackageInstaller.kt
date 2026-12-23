package com.bleperipheral.sim.plugin

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile
import org.json.JSONObject

/** Installs a web-plugin ZIP package into app-private plugin storage. */
class PluginPackageInstaller(
    private val pluginsRoot: File,
) {
    private val installLock = Any()

    fun install(packageFile: File): InstalledPlugin = synchronized(installLock) {
        require(packageFile.isFile) { "插件包不存在" }
        require(packageFile.length() in 1..PluginPackageContract.MAX_PACKAGE_BYTES) {
            "插件包大小不合法"
        }
        require(pluginsRoot.exists() || pluginsRoot.mkdirs()) { "无法创建插件目录" }

        val tempDir = File(pluginsRoot, ".install-${UUID.randomUUID()}").apply {
            require(mkdirs()) { "无法创建临时插件目录" }
        }
        try {
            extractPackage(packageFile, tempDir)
            verifyChecksums(tempDir)
            val manifest = parseManifest(tempDir)
            requireWebLayout(tempDir, manifest)

            val targetDir = File(pluginsRoot, manifest.id.safeDirectoryName())
            if (targetDir.exists() && !targetDir.deleteRecursively()) {
                error("无法替换旧插件：${manifest.id}")
            }
            require(tempDir.renameTo(targetDir)) { "无法安装插件：${manifest.id}" }
            return loadInstalled(targetDir, manifest.id)
                ?: error("安装后插件校验失败：${manifest.id}")
        } catch (error: Throwable) {
            tempDir.deleteRecursively()
            throw error
        }
    }

    fun listInstalled(): List<InstalledPlugin> = synchronized(installLock) {
        if (!pluginsRoot.exists()) return emptyList()
        return pluginsRoot.listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { directory -> loadInstalled(directory, null) }
    }

    fun findInstalled(pluginId: String): InstalledPlugin? = synchronized(installLock) {
        val directory = File(pluginsRoot, pluginId.safeDirectoryName())
        if (!directory.isDirectory) return null
        loadInstalled(directory, pluginId)
    }

    fun delete(pluginId: String): Boolean = synchronized(installLock) {
        val directory = File(pluginsRoot, pluginId.safeDirectoryName()).canonicalFile
        require(directory.toPath().startsWith(pluginsRoot.canonicalFile.toPath())) {
            "插件目录越界"
        }
        if (!directory.exists()) return false
        require(directory.deleteRecursively()) { "无法删除插件：$pluginId" }
        true
    }

    private fun loadInstalled(directory: File, expectedId: String?): InstalledPlugin? =
        runCatching {
            verifyChecksums(directory)
            val manifest = parseManifest(directory)
            require(expectedId == null || manifest.id == expectedId) {
                "插件目录与 manifest id 不一致"
            }
            requireWebLayout(directory, manifest)
            InstalledPlugin(
                manifest = manifest,
                directory = directory,
                profileFile = File(directory, PluginPackageContract.PROFILE_FILE),
            )
        }.getOrNull()

    private fun requireWebLayout(directory: File, manifest: PluginManifest) {
        require(File(directory, PluginPackageContract.PROFILE_FILE).isFile) {
            "插件包缺少 ${PluginPackageContract.PROFILE_FILE}"
        }
        val webRoot = File(directory, PluginPackageContract.WEB_ROOT)
        require(webRoot.isDirectory) { "插件包缺少 web 目录" }
        val entry = File(webRoot, manifest.runtime.entry)
        require(PluginPaths.isSafeRelativePath(manifest.runtime.entry)) {
            "runtime.entry 必须是安全的相对路径"
        }
        require(entry.canonicalFile.toPath().startsWith(webRoot.canonicalFile.toPath())) {
            "runtime.entry 越界"
        }
        require(entry.isFile) { "插件入口不存在：web/${manifest.runtime.entry}" }
    }

    private fun extractPackage(packageFile: File, outputDir: File) {
        val canonicalRoot = outputDir.canonicalFile.toPath()
        var extractedBytes = 0L
        ZipFile(packageFile).use { zip ->
            require(zip.size() in 1..PluginPackageContract.MAX_ENTRIES) { "插件包文件数过多" }
            zip.entries().asSequence().forEach { entry ->
                val name = entry.name
                require(PluginPaths.isSafeRelativePath(name.removeSuffix("/"))) {
                    "插件包路径非法：$name"
                }
                if (entry.isDirectory) return@forEach
                require(isAllowedPackagePath(name)) { "插件包包含不允许的文件：$name" }

                extractedBytes += entry.size.coerceAtLeast(0)
                require(extractedBytes <= PluginPackageContract.MAX_EXTRACTED_BYTES) {
                    "插件包解压后过大"
                }
                val output = File(outputDir, name)
                require(output.canonicalFile.toPath().startsWith(canonicalRoot)) {
                    "插件包路径越界：$name"
                }
                output.parentFile?.let { parent ->
                    require(parent.exists() || parent.mkdirs()) { "无法创建插件目录：$name" }
                }
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(output).use { stream ->
                        input.copyTo(stream, DEFAULT_BUFFER_SIZE)
                    }
                }
            }
        }
    }

    private fun verifyChecksums(directory: File) {
        val checksumFile = File(directory, PluginPackageContract.CHECKSUM_FILE)
        require(checksumFile.isFile) { "插件包缺少 ${PluginPackageContract.CHECKSUM_FILE}" }
        val expected = checksumFile.readLines()
            .filter { it.isNotBlank() }
            .associate { line ->
                val parts = line.trim().split(Regex("\\s+"), limit = 2)
                require(parts.size == 2) { "${PluginPackageContract.CHECKSUM_FILE} 格式错误" }
                parts[1] to parts[0].lowercase()
            }
        val actualFiles = directory.walkTopDown()
            .filter { it.isFile && it.name != PluginPackageContract.CHECKSUM_FILE }
            .associateBy { it.relativeTo(directory).invariantSeparatorsPath }
        require(actualFiles.isNotEmpty()) { "插件包为空" }
        actualFiles.forEach { (name, file) ->
            val expectedHash = expected[name]
                ?: error("${PluginPackageContract.CHECKSUM_FILE} 缺少 $name")
            require(file.sha256() == expectedHash) { "$name SHA-256 校验失败" }
        }
        require(expected.keys.all(actualFiles::containsKey)) {
            "${PluginPackageContract.CHECKSUM_FILE} 包含插件包中不存在的文件"
        }
    }

    private fun parseManifest(directory: File): PluginManifest {
        val file = File(directory, PluginPackageContract.MANIFEST_FILE)
        require(file.isFile) { "插件包缺少 ${PluginPackageContract.MANIFEST_FILE}" }
        return PluginManifest.parse(JSONObject(file.readText(Charsets.UTF_8)))
    }

    private fun isAllowedPackagePath(path: String): Boolean =
        path == PluginPackageContract.MANIFEST_FILE ||
            path == PluginPackageContract.PROFILE_FILE ||
            path == PluginPackageContract.README_FILE ||
            path == PluginPackageContract.CHECKSUM_FILE ||
            path.startsWith("${PluginPackageContract.WEB_ROOT}/")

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

    private fun String.safeDirectoryName(): String = PluginPaths.safeDirectoryName(this)

}
