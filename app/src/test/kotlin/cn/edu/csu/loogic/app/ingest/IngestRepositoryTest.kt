package cn.edu.csu.loogic.app.ingest

import android.content.Context
import cn.edu.csu.loogic.core.ingest.NotificationPayload
import cn.edu.csu.loogic.core.ingest.RejectReason
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage
import cn.edu.csu.loogic.core.store.InMemoryRawMessageStore
import cn.edu.csu.loogic.core.store.InsertResult
import cn.edu.csu.loogic.core.store.RawMessageStore
import cn.edu.csu.loogic.ingest.data.IngestRepository
import cn.edu.csu.loogic.ingest.data.IngestSettings
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * M1 采集仓库（数据层 + 丢弃原因 + 保留清理 + 清空）的 JVM 测试。
 *
 * 用 [InMemoryRawMessageStore] 替换 SQLite 实现、Robolectric 提供 SharedPreferences：
 * 规则本身在 core 已测过，这里验证「通知回调 → 入库 → 状态发布」和生命周期操作是否真的串起来。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IngestRepositoryTest {

    private lateinit var settings: IngestSettings
    private lateinit var store: InMemoryRawMessageStore
    private lateinit var repository: IngestRepository

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        settings = IngestSettings(context)
        store = InMemoryRawMessageStore()
        repository = IngestRepository(
            store = store,
            settings = settings,
            ownPackage = "cn.edu.csu.loogic.debug",
        )
    }

    @After
    fun tearDown() {
        repository.shutdown()
    }

    private fun payload(
        text: String = "明天下午三点开会",
        sourcePackage: String = "com.tencent.mm",
        postedAtMillis: Long = System.currentTimeMillis(),
    ) = NotificationPayload(
        sourcePackage = sourcePackage,
        conversationKey = "conv-1",
        conversationTitle = "三人小组",
        postedAtMillis = postedAtMillis,
        channel = IngestChannel.NOTIFICATION,
        text = text,
    )

    private fun oldMessage(receivedAtMillis: Long) = RawMessage(
        id = "old-1",
        sourcePackage = "com.tencent.mm",
        conversationKey = "conv-1",
        conversationTitle = "三人小组",
        sender = null,
        text = "很久以前的消息",
        receivedAtMillis = receivedAtMillis,
        capturedAtMillis = receivedAtMillis,
        channel = IngestChannel.NOTIFICATION,
        confidence = 0.9f,
        contentComplete = true,
    )

    private fun awaitUntil(label: String, timeoutMillis: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("等待超时：$label")
    }

    @Test
    fun `允许应用的通知入库并发布状态`() {
        repository.ingest(payload())

        awaitUntil("消息入库并发布状态") {
            store.recent(10).isNotEmpty() && repository.state.value.totalCount == 1
        }

        assertEquals(1, store.recent(10).size)
        val state = repository.state.value
        assertTrue(state.recent.isNotEmpty())
        assertEquals(1, state.totalCount)
        assertEquals(IngestChannel.NOTIFICATION, state.recent.single().channel)
        assertNull(state.lastError)
    }

    @Test
    fun `关闭采集后消息被丢弃并计入原因`() {
        settings.setCaptureEnabled(false)

        repository.ingest(payload())

        awaitUntil("丢弃计数更新") {
            repository.state.value.rejectCounts[RejectReason.CAPTURE_DISABLED] == 1
        }
        assertTrue(store.recent(10).isEmpty())
        assertEquals(RejectReason.CAPTURE_DISABLED, repository.state.value.lastRejection?.reason)
    }

    @Test
    fun `用户主动输入不受采集开关限制`() {
        settings.setCaptureEnabled(false)

        repository.ingestUserProvided("明天下午三点开会", channel = IngestChannel.MANUAL)

        awaitUntil("用户输入入库") { store.recent(10).isNotEmpty() }
        val saved = store.recent(10).single()
        assertEquals(IngestChannel.MANUAL, saved.channel)
        assertEquals("手动录入", saved.conversationTitle)
    }

    @Test
    fun `过期原文按保留天数清理`() {
        settings.setRetentionDays(7)
        store.insert(listOf(oldMessage(System.currentTimeMillis() - 10L * 24 * 60 * 60 * 1000)))

        repository.purgeExpired()

        awaitUntil("过期原文被清理") { store.recent(10).isEmpty() }
    }

    @Test
    fun `清空会删除原文并重置丢弃计数`() {
        repository.ingest(payload())
        awaitUntil("消息入库") { store.recent(10).isNotEmpty() }

        repository.clearAll()

        awaitUntil("清空并重置状态") {
            store.recent(10).isEmpty() &&
                repository.state.value.totalCount == 0 &&
                repository.state.value.rejectCounts.isEmpty()
        }
    }

    @Test
    fun `最近消息可同步读取`() {
        repository.ingest(payload())
        awaitUntil("消息入库") { store.recent(10).isNotEmpty() }

        val recent = repository.recentBlocking(limit = 5)

        assertNotNull(recent)
        assertEquals(1, recent.size)
    }

    @Test
    fun `写入新消息时顺带清理过期原文`() {
        settings.setRetentionDays(7)
        store.insert(listOf(oldMessage(System.currentTimeMillis() - 10L * 24 * 60 * 60 * 1000)))

        repository.ingest(payload())

        awaitUntil("过期原文被顺带清理且新消息入库") {
            // 单次快照再断言：清理与插入之间列表会短暂为空，连续两次 recent() 可能读到撕裂状态
            val recent = store.recent(10)
            recent.size == 1 && recent.single().id != "old-1"
        }
    }

    @Test
    fun `清空完成回调在真正清空后触发`() {
        repository.ingest(payload())
        awaitUntil("消息入库") { store.recent(10).isNotEmpty() }
        val callbackRan = AtomicBoolean(false)
        val emptyWhenCallback = AtomicBoolean(false)
        val reportedSuccess = AtomicReference<Boolean?>(null)

        repository.clearAll { success ->
            reportedSuccess.set(success)
            emptyWhenCallback.set(store.recent(10).isEmpty())
            callbackRan.set(true)
        }

        awaitUntil("清空完成回调触发") { callbackRan.get() }
        assertEquals("回调成功标志", true, reportedSuccess.get())
        assertTrue("回调触发时数据库应已清空（不能先提示后清空）", emptyWhenCallback.get())
        assertTrue(store.recent(10).isEmpty())
    }

    @Test
    fun `清空失败时回传失败并记录错误`() {
        // 模拟清空失败（例如磁盘错误）：界面必须能拿到 false 并提示失败，而不是先显示"已清空"
        val failingStore = object : RawMessageStore {
            private val delegate = InMemoryRawMessageStore()

            override fun insert(messages: List<RawMessage>) = delegate.insert(messages)
            override fun recent(limit: Int) = delegate.recent(limit)
            override fun countSince(sinceMillis: Long) = delegate.countSince(sinceMillis)
            override fun purgeBefore(cutoffMillis: Long) = delegate.purgeBefore(cutoffMillis)
            override fun clear(): Int = throw IllegalStateException("模拟磁盘写入失败")
        }
        val failingRepository = IngestRepository(
            store = failingStore,
            settings = settings,
            ownPackage = "cn.edu.csu.loogic.debug",
        )
        val reportedSuccess = AtomicReference<Boolean?>(null)

        try {
            failingRepository.clearAll { success -> reportedSuccess.set(success) }

            awaitUntil("清空失败回调触发") { reportedSuccess.get() != null }
            assertEquals(false, reportedSuccess.get())
            assertNotNull("失败原因应进入状态，便于自检报告排查", failingRepository.state.value.lastError)
        } finally {
            failingRepository.shutdown()
        }
    }

    @Test
    fun `清理频率受节流控制`() {
        val countingStore = CountingStore()
        val throttled = IngestRepository(
            store = countingStore,
            settings = settings,
            ownPackage = "cn.edu.csu.loogic.debug",
            purgeIntervalMillis = 60L * 60L * 1000L,
        )
        try {
            throttled.ingest(payload(text = "明天下午三点开会"))
            throttled.ingest(payload(text = "后天上午十点交报告"))
            throttled.ingest(payload(text = "下周一交材料"))
            awaitUntil("三条消息入库") { throttled.state.value.totalCount == 3 }
            assertEquals("同一小时内只应顺带清理一次", 1, countingStore.purgeCalls.get())
        } finally {
            throttled.shutdown()
        }
    }

    @Test
    fun `shutdown 会等待已排队写入完成`() {
        val queuedStore = InMemoryRawMessageStore()
        val queued = IngestRepository(
            store = queuedStore,
            settings = settings,
            ownPackage = "cn.edu.csu.loogic.debug",
        )
        queued.ingest(payload(text = "明天下午三点开会"))
        queued.shutdown()

        // shutdown 返回后，已排队的写入必须已经落库（否则新容器会与它抢 SQLite）
        assertEquals(1, queuedStore.recent(10).size)
    }

    @Test
    fun `刷新时也会顺带清理过期原文`() {
        settings.setRetentionDays(7)
        store.insert(listOf(oldMessage(System.currentTimeMillis() - 10L * 24 * 60 * 60 * 1000)))
        val refreshing = IngestRepository(
            store = store,
            settings = settings,
            ownPackage = "cn.edu.csu.loogic.debug",
            purgeIntervalMillis = 0L,
        )
        try {
            refreshing.refresh()

            awaitUntil("刷新后过期原文被清理") { store.recent(10).isEmpty() }
        } finally {
            refreshing.shutdown()
        }
    }

    @Test
    fun `todayCount 按注入时钟统计而不是真实日期`() {
        val fixedNow = java.time.LocalDateTime.of(2026, 5, 1, 10, 0)
            .atZone(java.time.ZoneId.of("Asia/Shanghai"))
            .toInstant()
            .toEpochMilli()
        val clocked = IngestRepository(
            store = store,
            settings = settings,
            ownPackage = "cn.edu.csu.loogic.debug",
            clock = { fixedNow },
            purgeIntervalMillis = 0L,
        )
        try {
            clocked.ingest(payload())

            awaitUntil("按注入时钟统计今日入库") { clocked.state.value.todayCount == 1 }
            assertEquals(1, clocked.state.value.totalCount)
        } finally {
            clocked.shutdown()
        }
    }

    @Test
    fun `刷新不会把最近事件时间改成刷新时刻`() {
        var now = 1_700_000_000_000L
        val countingStore = CountingStore()
        val clocked = IngestRepository(
            store = countingStore,
            settings = settings,
            ownPackage = "cn.edu.csu.loogic.debug",
            clock = { now },
        )
        try {
            clocked.ingest(payload())
            awaitUntil("消息入库并记录最近事件") { clocked.state.value.lastEventAtMillis != null }
            val firstEventAt = clocked.state.value.lastEventAtMillis

            now += 60_000L
            val readsBefore = countingStore.recentCalls.get()
            clocked.refresh()
            // 等到 refresh 的 publish 真正读了一次库（不依赖 sleep 猜测时序）
            awaitUntil("刷新发布状态") { countingStore.recentCalls.get() > readsBefore }

            assertEquals("普通刷新不应改写最近事件时间", firstEventAt, clocked.state.value.lastEventAtMillis)
        } finally {
            clocked.shutdown()
        }
    }

    @Test
    fun `清空后最近事件时间重置为空`() {
        repository.ingest(payload())
        awaitUntil("消息入库并记录最近事件") { repository.state.value.lastEventAtMillis != null }
        val cleared = java.util.concurrent.CountDownLatch(1)

        repository.clearAll { cleared.countDown() }

        assertTrue("清空应完成", cleared.await(3, java.util.concurrent.TimeUnit.SECONDS))
        awaitUntil("清空状态发布") { repository.state.value.totalCount == 0 }
        assertNull("清空后不应保留最近事件时间", repository.state.value.lastEventAtMillis)
    }

    @Test
    fun `只有被丢弃的消息时不更新最近事件时间`() {
        settings.setCaptureEnabled(false)

        repository.ingest(payload())

        awaitUntil("丢弃计数更新") {
            repository.state.value.rejectCounts[RejectReason.CAPTURE_DISABLED] == 1
        }
        assertNull("没有消息成功入库时不应记录最近事件时间", repository.state.value.lastEventAtMillis)
    }

    /** 统计 purge 调用次数的内存仓库。 */
    private class CountingStore(
        private val delegate: InMemoryRawMessageStore = InMemoryRawMessageStore(),
    ) : RawMessageStore {
        val purgeCalls = AtomicInteger(0)
        val recentCalls = AtomicInteger(0)

        override fun insert(messages: List<RawMessage>): InsertResult = delegate.insert(messages)

        override fun recent(limit: Int): List<RawMessage> {
            recentCalls.incrementAndGet()
            return delegate.recent(limit)
        }

        override fun countSince(sinceMillis: Long): Int = delegate.countSince(sinceMillis)

        override fun purgeBefore(cutoffMillis: Long): Int {
            purgeCalls.incrementAndGet()
            return delegate.purgeBefore(cutoffMillis)
        }

        override fun clear(): Int = delegate.clear()
    }
}
