package com.bleperipheral.sim

internal fun validatePluginCommit(
    expectedUploadId: String,
    requestedUploadId: String,
    expectedSize: Long,
    requestedSize: Long,
): String? = when {
    requestedUploadId != expectedUploadId -> "上传会话不匹配"
    requestedSize != expectedSize -> "插件包大小不匹配"
    else -> null
}
