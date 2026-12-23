package com.bleperipheral.sim

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginUploadProtocolTest {

    @Test
    fun `accepts a matching upload commit`() {
        assertNull(
            validatePluginCommit(
                expectedUploadId = "upload-1",
                requestedUploadId = "upload-1",
                expectedSize = 1234L,
                requestedSize = 1234L,
            ),
        )
    }

    @Test
    fun `rejects an upload id mismatch`() {
        assertEquals(
            "上传会话不匹配",
            validatePluginCommit(
                expectedUploadId = "upload-1",
                requestedUploadId = "upload-2",
                expectedSize = 1234L,
                requestedSize = 1234L,
            ),
        )
    }

    @Test
    fun `rejects a package size mismatch`() {
        assertEquals(
            "插件包大小不匹配",
            validatePluginCommit(
                expectedUploadId = "upload-1",
                requestedUploadId = "upload-1",
                expectedSize = 1234L,
                requestedSize = 999L,
            ),
        )
    }
}
