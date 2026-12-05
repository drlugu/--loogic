package cn.edu.csu.loogic.app.ingest

import android.content.Context
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage
import cn.edu.csu.loogic.ingest.data.SqliteRawMessageStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * M1 原始消息 SQLite 持久化（真实 SQLite + Robolectric）的读写语义测试。
 *
 * 覆盖幂等写入、时间倒序、时间点统计、按保留期清理与清空；这些是采集链路的落库边界，
 * 之前只有 core 的内存实现测试，SQLite 实现没有测试。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SqliteRawMessageStoreTest {

    private lateinit var context: Context
    private lateinit var store: SqliteRawMessageStore

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(DB_NAME)
        store = SqliteRawMessageStore(context, DB_NAME)
    }

    @After
    fun tearDown() {
        store.close()
    }

    private fun message(
        id: String = "m-1",
        receivedAtMillis: Long = 1_764_000_000_000L,
        channel: IngestChannel = IngestChannel.NOTIFICATION,
        sender: String? = "张三",
        text: String = "明天下午三点开会",
    ) = RawMessage(
        id = id,
        sourcePackage = "com.tencent.mm",
        conversationKey = "conv-1",
        conversationTitle = "三人小组",
        sender = sender,
        text = text,
        receivedAtMillis = receivedAtMillis,
        capturedAtMillis = receivedAtMillis + 500L,
        channel = channel,
        confidence = 0.9f,
        contentComplete = true,
    )

    @Test
    fun `写入后可完整读回`() {
        val original = message()

        val result = store.insert(listOf(original))

        assertEquals(1, result.inserted)
        assertEquals(0, result.duplicates)
        assertEquals(listOf(original), store.recent(10))
    }

    @Test
    fun `相同 ID 视为重复 不覆盖已有内容`() {
        val first = message(text = "原始内容")
        val duplicate = message(text = "不同内容")

        assertEquals(1, store.insert(listOf(first)).inserted)
        val second = store.insert(listOf(duplicate))

        assertEquals(0, second.inserted)
        assertEquals(1, second.duplicates)
        assertEquals("原始内容", store.recent(10).single().text)
    }

    @Test
    fun `recent 按接收时间倒序并限制条数`() {
        store.insert(
            listOf(
                message(id = "a", receivedAtMillis = 1_000L),
                message(id = "b", receivedAtMillis = 3_000L),
                message(id = "c", receivedAtMillis = 2_000L),
            ),
        )

        assertEquals(listOf("b", "c", "a"), store.recent(10).map { it.id })
        assertEquals(listOf("b", "c"), store.recent(2).map { it.id })
        assertTrue(store.recent(0).isEmpty())
    }

    @Test
    fun `countSince 只统计其后的消息`() {
        store.insert(
            listOf(
                message(id = "old", receivedAtMillis = 1_000L),
                message(id = "new", receivedAtMillis = 5_000L),
            ),
        )

        assertEquals(2, store.countSince(0L))
        assertEquals(1, store.countSince(3_000L))
        assertEquals(0, store.countSince(9_000L))
    }

    @Test
    fun `purgeBefore 删除早于截止时间的数据并返回条数`() {
        store.insert(
            listOf(
                message(id = "old", receivedAtMillis = 1_000L),
                message(id = "new", receivedAtMillis = 5_000L),
            ),
        )

        assertEquals(1, store.purgeBefore(3_000L))
        assertEquals(listOf("new"), store.recent(10).map { it.id })
    }

    @Test
    fun `clear 清空并返回删除条数`() {
        store.insert(listOf(message(id = "a", receivedAtMillis = 1_000L), message(id = "b", receivedAtMillis = 2_000L)))

        assertEquals(2, store.clear())
        assertTrue(store.recent(10).isEmpty())
    }

    @Test
    fun `数据库升级未写迁移时拒绝静默失败`() {
        store.insert(listOf(message()))
        val database = store.writableDatabase

        val error = runCatching { store.onUpgrade(database, 1, 2) }.exceptionOrNull()

        assertTrue("升级必须抛错而不是静默 no-op：$error", error is IllegalStateException)
        // 抛错后旧数据仍在
        assertEquals(1, store.recent(10).size)
    }

    private companion object {
        const val DB_NAME = "test_ingest.db"
    }
}
