package cn.edu.csu.loogic.core.store

import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InMemoryRawMessageStoreTest {

    private fun message(
        id: String,
        text: String = "周五见",
        receivedAt: Long = 1_000L,
        channel: IngestChannel = IngestChannel.NOTIFICATION,
    ) = RawMessage(
        id = id,
        sourcePackage = "com.tencent.mm",
        conversationKey = "conv",
        conversationTitle = "张三",
        sender = "张三",
        text = text,
        receivedAtMillis = receivedAt,
        capturedAtMillis = receivedAt,
        channel = channel,
        confidence = 0.9f,
        contentComplete = true,
    )

    @Test
    fun `写入同 ID 两次只保留一条`() {
        val store = InMemoryRawMessageStore()
        val first = store.insert(listOf(message("a")))
        val second = store.insert(listOf(message("a")))

        assertEquals(InsertResult(inserted = 1, duplicates = 0), first)
        assertEquals(InsertResult(inserted = 0, duplicates = 1), second)
        assertEquals(1, store.recent(10).size)
    }

    @Test
    fun `按接收时间倒序返回`() {
        val store = InMemoryRawMessageStore()
        store.insert(
            listOf(
                message("a", receivedAt = 100L),
                message("b", receivedAt = 300L),
                message("c", receivedAt = 200L),
            ),
        )

        assertEquals(listOf("b", "c", "a"), store.recent(10).map { it.id })
        assertEquals(listOf("b", "c"), store.recent(2).map { it.id })
        assertTrue(store.recent(0).isEmpty())
    }

    @Test
    fun `按时间点统计`() {
        val store = InMemoryRawMessageStore()
        store.insert(
            listOf(
                message("a", receivedAt = 100L),
                message("b", receivedAt = 200L),
                message("c", receivedAt = 300L),
            ),
        )

        assertEquals(3, store.countSince(0L))
        assertEquals(2, store.countSince(200L))
        assertEquals(0, store.countSince(400L))
    }

    @Test
    fun `清理早于截止时间的数据`() {
        val store = InMemoryRawMessageStore()
        store.insert(
            listOf(
                message("a", receivedAt = 100L),
                message("b", receivedAt = 200L),
                message("c", receivedAt = 300L),
            ),
        )

        assertEquals(2, store.purgeBefore(250L))
        assertEquals(listOf("c"), store.recent(10).map { it.id })
    }

    @Test
    fun `清空返回删除条数`() {
        val store = InMemoryRawMessageStore()
        store.insert(listOf(message("a"), message("b")))

        assertEquals(2, store.clear())
        assertTrue(store.recent(10).isEmpty())
    }

    @Test
    fun `构造时传入的初始数据可读`() {
        val store = InMemoryRawMessageStore(listOf(message("a", receivedAt = 500L)))

        assertEquals(1, store.recent(10).size)
    }
}
