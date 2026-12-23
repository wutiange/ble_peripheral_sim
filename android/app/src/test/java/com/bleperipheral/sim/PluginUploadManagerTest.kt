package com.bleperipheral.sim

import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginUploadManagerTest {

    @Test
    fun `assembles chunks and returns the validated package file`() {
        val cacheDir = Files.createTempDirectory("plugin-upload-").toFile()
        try {
            val manager = PluginUploadManager(cacheDir)
            val begin = manager.begin("session-1", "upload-1", 4L, "plugin.zip")
            assertTrue(begin is PluginUploadBeginResult.Started)

            assertNull(manager.append("session-1", byteArrayOf(1, 2)))
            assertNull(manager.append("session-1", byteArrayOf(3, 4)))
            val commit = manager.takeForCommit(
                sessionId = "session-1",
                requestedUploadId = "upload-1",
                requestedSize = 4L,
                expectedSha256 = null,
            )
            assertTrue(commit is PluginUploadCommitResult.Ready)

            val file = (commit as PluginUploadCommitResult.Ready).file
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), file.readBytes())
            file.delete()
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects mismatched upload id and removes temporary file`() {
        val cacheDir = Files.createTempDirectory("plugin-upload-").toFile()
        try {
            val manager = PluginUploadManager(cacheDir)
            manager.begin("session-1", "upload-1", 2L, "plugin.zip")
            manager.append("session-1", byteArrayOf(1, 2))

            val commit = manager.takeForCommit(
                sessionId = "session-1",
                requestedUploadId = "upload-2",
                requestedSize = 2L,
                expectedSha256 = null,
            )

            assertEquals(
                PluginUploadCommitResult.Rejected("上传会话不匹配"),
                commit,
            )
            assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
