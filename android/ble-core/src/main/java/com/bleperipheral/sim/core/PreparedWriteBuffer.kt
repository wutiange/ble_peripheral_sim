package com.bleperipheral.sim.core

import java.io.ByteArrayOutputStream
import java.util.SortedMap
import java.util.TreeMap

/** 按 offset 收集 GATT prepared write 分片，拒绝重叠和空洞。 */
internal class PreparedWriteBuffer {

    private val chunks: SortedMap<Int, ByteArray> = TreeMap()

    fun append(offset: Int, value: ByteArray): Boolean {
        if (offset < 0 || overlapsExistingChunk(offset, value.size)) return false
        chunks[offset] = value.copyOf()
        return true
    }

    fun assemble(): ByteArray? {
        val output = ByteArrayOutputStream()
        var expectedOffset = 0
        for ((offset, value) in chunks) {
            if (offset != expectedOffset) return null
            output.write(value)
            expectedOffset += value.size
        }
        return output.toByteArray().takeIf { it.isNotEmpty() }
    }

    fun clear() = chunks.clear()

    private fun overlapsExistingChunk(offset: Int, length: Int): Boolean {
        if (length == 0) return chunks.containsKey(offset)
        val candidateEnd = offset.toLong() + length
        return chunks.any { (existingOffset, existingValue) ->
            val existingEnd = existingOffset.toLong() + existingValue.size
            offset.toLong() < existingEnd && existingOffset < candidateEnd
        }
    }
}
