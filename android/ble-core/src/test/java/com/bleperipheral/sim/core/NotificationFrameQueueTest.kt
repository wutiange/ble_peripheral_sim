package com.bleperipheral.sim.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class NotificationFrameQueueTest {

    private val characteristicUuid = UUID.fromString("12345678-1234-5678-1234-56789abcdef3")

    @Test
    fun `完整发送一帧后才报告完成`() {
        val queue = NotificationFrameQueue(maxQueuedPackets = 10)
        queue.enqueue(characteristicUuid, listOf(byteArrayOf(1), byteArrayOf(2)), confirm = false)

        assertArrayEquals(byteArrayOf(1), queue.peekPacket()?.value)
        assertEquals(characteristicUuid, queue.currentCharacteristicUuid())
        assertFalse(queue.markPacketSent(success = true).completedFrame)
        assertArrayEquals(byteArrayOf(2), queue.peekPacket()?.value)
        assertTrue(queue.markPacketSent(success = true).completedFrame)
        assertEquals(null, queue.currentCharacteristicUuid())
    }

    @Test
    fun `发送失败会丢弃当前帧剩余分片而不是继续半帧`() {
        val queue = NotificationFrameQueue(maxQueuedPackets = 10)
        queue.enqueue(
            characteristicUuid,
            listOf(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3)),
            confirm = false,
        )
        queue.enqueue(characteristicUuid, listOf(byteArrayOf(4)), confirm = false)
        queue.peekPacket()

        val result = queue.markPacketSent(success = false)

        assertEquals(3, result.discardedPackets)
        assertArrayEquals(byteArrayOf(4), queue.peekPacket()?.value)
    }

    @Test
    fun `队列满时优先丢弃尚未开始发送的旧帧`() {
        val queue = NotificationFrameQueue(maxQueuedPackets = 4)
        queue.enqueue(characteristicUuid, listOf(byteArrayOf(1), byteArrayOf(2)), confirm = false)
        queue.enqueue(characteristicUuid, listOf(byteArrayOf(3), byteArrayOf(4)), confirm = false)

        val result = queue.enqueue(
            characteristicUuid,
            listOf(byteArrayOf(5), byteArrayOf(6)),
            confirm = false,
        )

        assertTrue(result.accepted)
        assertEquals(1, result.droppedFrames)
    }
}
