package com.bleperipheral.sim.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreparedWriteBufferTest {

    @Test
    fun `乱序分片可以按 offset 拼回`() {
        val buffer = PreparedWriteBuffer()

        assertTrue(buffer.append(offset = 2, value = byteArrayOf(3, 4)))
        assertTrue(buffer.append(offset = 0, value = byteArrayOf(1, 2)))

        assertArrayEquals(byteArrayOf(1, 2, 3, 4), buffer.assemble())
    }

    @Test
    fun `存在空洞时拒绝组装`() {
        val buffer = PreparedWriteBuffer()
        buffer.append(offset = 0, value = byteArrayOf(1))
        buffer.append(offset = 2, value = byteArrayOf(3))

        assertNull(buffer.assemble())
    }

    @Test
    fun `重叠分片被拒绝`() {
        val buffer = PreparedWriteBuffer()
        assertTrue(buffer.append(offset = 0, value = byteArrayOf(1, 2, 3)))

        assertFalse(buffer.append(offset = 2, value = byteArrayOf(4)))
    }
}
