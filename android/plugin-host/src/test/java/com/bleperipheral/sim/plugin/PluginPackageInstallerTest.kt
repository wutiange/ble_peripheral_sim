package com.bleperipheral.sim.plugin

import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginPackageInstallerTest {

    @Test
    fun `installs a valid web plugin package`() {
        val root = File(System.getProperty("java.io.tmpdir"), "plugin-test-${UUID.randomUUID()}")
        val pluginsRoot = File(root, "plugins")
        val packageFile = File(root, "example-web.zip")
        root.mkdirs()

        val manifest = """
        {
          "schemaVersion": 1,
          "id": "com.bleperipheral.example.web",
          "name": "Web Example",
          "version": "1.0.0",
          "description": "test",
          "runtime": {
            "format": "web",
            "apiVersion": 1,
            "pluginCoreVersion": "0.1.0",
            "entry": "index.html"
          },
          "configFields": []
        }
        """.trimIndent()
        val files = mapOf(
            "plugin.json" to manifest.toByteArray(),
            "profile.json" to "{}".toByteArray(),
            "README.md" to "# test\n".toByteArray(),
            "README.en.md" to "# test (English)\n".toByteArray(),
            "web/index.html" to "<div id=\"root\"></div>".toByteArray(),
            "web/assets/app.js" to "console.log('plugin')".toByteArray(),
        )
        val checksums = files.entries.joinToString("\n") { (name, bytes) ->
            "${sha256(bytes)}  $name"
        }

        ZipOutputStream(packageFile.outputStream()).use { zip ->
            files.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("SHA256SUMS"))
            zip.write(checksums.toByteArray())
            zip.closeEntry()
        }

        val installer = PluginPackageInstaller(pluginsRoot)
        val installed = installer.install(packageFile)
        assertEquals("com.bleperipheral.example.web", installed.id)
        assertTrue(File(installed.webRoot, installed.manifest.runtime.entry).isFile)
        assertTrue(installed.profileFile.isFile)
        assertEquals(1, installer.listInstalled().size)
        assertNotNull(installer.findInstalled("com.bleperipheral.example.web"))
        assertTrue(installer.delete("com.bleperipheral.example.web"))
        assertEquals(0, installer.listInstalled().size)
        root.deleteRecursively()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects packages with checksum mismatches`() {
        val root = File(System.getProperty("java.io.tmpdir"), "plugin-test-${UUID.randomUUID()}")
        val packageFile = File(root, "bad-web.zip")
        root.mkdirs()
        val manifest = """
        {
          "schemaVersion": 1,
          "id": "com.bleperipheral.example.bad",
          "name": "Bad Web Example",
          "version": "1.0.0",
          "runtime": {
            "format": "web",
            "apiVersion": 1,
            "pluginCoreVersion": "0.1.0",
            "entry": "index.html"
          },
          "configFields": []
        }
        """.trimIndent()
        val files = mapOf(
            "plugin.json" to manifest.toByteArray(),
            "profile.json" to "{}".toByteArray(),
            "web/index.html" to "<div></div>".toByteArray(),
        )
        val checksums = files.entries.joinToString("\n") { (name, bytes) ->
            "${sha256(bytes)}  $name"
        }

        ZipOutputStream(packageFile.outputStream()).use { zip ->
            files.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(if (name == "web/index.html") "tampered".toByteArray() else bytes)
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("SHA256SUMS"))
            zip.write(checksums.toByteArray())
            zip.closeEntry()
        }

        try {
            PluginPackageInstaller(File(root, "plugins")).install(packageFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `rejects non-ZIP contents with a zip extension`() {
        val root = kotlin.io.path.createTempDirectory("plugin-test-").toFile()
        try {
            val packageFile = File(root, "invalid.zip").apply { writeText("invalid archive") }
            val installer = PluginPackageInstaller(File(root, "plugins"))

            assertThrows(ZipException::class.java) { installer.install(packageFile) }
            assertTrue(installer.listInstalled().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
