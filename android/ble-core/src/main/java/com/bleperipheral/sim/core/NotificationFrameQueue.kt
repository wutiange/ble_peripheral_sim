package com.bleperipheral.sim.core

import java.util.UUID

/** 以完整帧为单位排队 GATT 通知，失败时不会把半帧继续推给 central。 */
internal class NotificationFrameQueue(
    private val maxQueuedPackets: Int,
) {

    data class EnqueueResult(
        val accepted: Boolean,
        val droppedFrames: Int,
    )

    data class PacketResult(
        val completedFrame: Boolean,
        val discardedPackets: Int,
    )

    data class QueuedPacket(
        val characteristicUuid: UUID,
        val value: ByteArray,
        val confirm: Boolean,
    )

    private class Frame(
        val characteristicUuid: UUID,
        val confirm: Boolean,
        val packets: ArrayDeque<ByteArray>,
    )

    private val pendingFrames = ArrayDeque<Frame>()
    private var activeFrame: Frame? = null
    private var queuedPacketCount = 0

    init {
        require(maxQueuedPackets > 0) { "maxQueuedPackets 必须大于 0" }
    }

    fun enqueue(
        characteristicUuid: UUID,
        packets: List<ByteArray>,
        confirm: Boolean,
    ): EnqueueResult {
        if (packets.isEmpty()) return EnqueueResult(accepted = false, droppedFrames = 0)
        if (packets.size > maxQueuedPackets) {
            return EnqueueResult(accepted = false, droppedFrames = 0)
        }

        var droppedFrames = 0
        while (queuedPacketCount + packets.size > maxQueuedPackets && pendingFrames.isNotEmpty()) {
            val dropped = pendingFrames.removeFirst()
            queuedPacketCount -= dropped.packets.size
            droppedFrames += 1
        }
        if (queuedPacketCount + packets.size > maxQueuedPackets) {
            return EnqueueResult(accepted = false, droppedFrames = droppedFrames)
        }

        pendingFrames.addLast(
            Frame(
                characteristicUuid = characteristicUuid,
                confirm = confirm,
                packets = ArrayDeque(packets),
            ),
        )
        queuedPacketCount += packets.size
        return EnqueueResult(accepted = true, droppedFrames = droppedFrames)
    }

    fun peekPacket(): QueuedPacket? {
        if (activeFrame == null) activeFrame = pendingFrames.removeFirstOrNull()
        val frame = activeFrame ?: return null
        val value = frame.packets.firstOrNull() ?: return null
        return QueuedPacket(
            characteristicUuid = frame.characteristicUuid,
            value = value,
            confirm = frame.confirm,
        )
    }

    fun currentCharacteristicUuid(): UUID? = activeFrame?.characteristicUuid

    fun markPacketSent(success: Boolean): PacketResult {
        val frame = activeFrame
            ?: return PacketResult(completedFrame = false, discardedPackets = 0)
        if (!success) {
            val discardedPackets = frame.packets.size
            queuedPacketCount -= discardedPackets
            activeFrame = null
            return PacketResult(completedFrame = false, discardedPackets = discardedPackets)
        }

        frame.packets.removeFirst()
        queuedPacketCount -= 1
        if (frame.packets.isNotEmpty()) {
            return PacketResult(completedFrame = false, discardedPackets = 0)
        }

        activeFrame = null
        return PacketResult(completedFrame = true, discardedPackets = 0)
    }

    fun clear() {
        pendingFrames.clear()
        activeFrame = null
        queuedPacketCount = 0
    }
}
