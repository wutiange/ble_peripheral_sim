package com.bleperipheral.sim

import com.bleperipheral.sim.plugin.PluginPackageContract
import com.bleperipheral.sim.plugin.PluginPackageDigest
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal sealed interface PluginUploadBeginResult {
    data class Started(val uploadId: String) : PluginUploadBeginResult
    data class Rejected(val message: String) : PluginUploadBeginResult
}

internal sealed interface PluginUploadCommitResult {
    data class Ready(val file: File) : PluginUploadCommitResult
    data class Rejected(val message: String) : PluginUploadCommitResult
}

/** Owns temporary plugin uploads and validates their chunk and commit protocol. */
internal class PluginUploadManager(
    private val cacheDir: File,
) {
    private val uploads = ConcurrentHashMap<String, UploadState>()

    fun begin(
        sessionId: String,
        uploadId: String,
        size: Long,
        fileName: String,
    ): PluginUploadBeginResult {
        if (size <= 0 || size > PluginPackageContract.MAX_PACKAGE_BYTES) {
            return PluginUploadBeginResult.Rejected("插件包大小不合法")
        }
        if (!fileName.endsWith(".zip", ignoreCase = true)) {
            return PluginUploadBeginResult.Rejected("请选择 .zip 插件包")
        }

        val resolvedUploadId = uploadId.ifBlank { UUID.randomUUID().toString() }
        uploads.remove(sessionId)?.delete()
        val file = File.createTempFile("plugin-", ".zip", cacheDir)
        uploads[sessionId] = UploadState(
            uploadId = resolvedUploadId,
            file = file,
            expectedSize = size,
        )
        return PluginUploadBeginResult.Started(resolvedUploadId)
    }

    fun append(sessionId: String, data: ByteArray): String? {
        val upload = uploads[sessionId]
            ?: return "收到未关联上传的二进制帧：${data.size}B"
        if (upload.append(data)) return null
        return "插件上传失败：${upload.error ?: "写入失败"}"
    }

    fun takeForCommit(
        sessionId: String,
        requestedUploadId: String,
        requestedSize: Long,
        expectedSha256: String?,
    ): PluginUploadCommitResult {
        val upload = uploads.remove(sessionId)
            ?: return PluginUploadCommitResult.Rejected("没有进行中的插件上传")
        validatePluginCommit(
            expectedUploadId = upload.uploadId,
            requestedUploadId = requestedUploadId,
            expectedSize = upload.expectedSize,
            requestedSize = requestedSize,
        )?.let { error ->
            upload.delete()
            return PluginUploadCommitResult.Rejected(error)
        }
        upload.error?.let { error ->
            upload.delete()
            return PluginUploadCommitResult.Rejected(error)
        }
        if (upload.bytesReceived != upload.expectedSize) {
            upload.delete()
            return PluginUploadCommitResult.Rejected("插件包上传不完整")
        }
        val expectedHash = expectedSha256?.takeIf(String::isNotBlank)
        if (expectedHash != null &&
            PluginPackageDigest.sha256(upload.file) != expectedHash.lowercase()
        ) {
            upload.delete()
            return PluginUploadCommitResult.Rejected("插件包 SHA-256 不匹配")
        }
        return PluginUploadCommitResult.Ready(upload.file)
    }

    fun discard(sessionId: String) {
        uploads.remove(sessionId)?.delete()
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
}
