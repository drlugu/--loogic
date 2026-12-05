package cn.edu.csu.loogic.app.data

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import cn.edu.csu.loogic.app.calendar.CalendarGateway
import cn.edu.csu.loogic.app.calendar.FakeCalendarProvider
import cn.edu.csu.loogic.core.calendar.CalendarEventSpec
import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentDirection
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.Evidence
import cn.edu.csu.loogic.core.commitment.Owner
import cn.edu.csu.loogic.core.commitment.TimeExpr
import cn.edu.csu.loogic.core.commitment.TimePrecision
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 仓储层状态机与确认流程的真实测试（Robolectric + 真 SQLite）。
 *
 * 覆盖此前完全无测试的部分：
 * 1. [CommitmentRepository.confirm] 的状态防护（P1 发现的潜在崩溃点）与各 [ConfirmOutcome] 分支；
 * 2. [CommitmentRepository.updateTime] 对已排期承诺的拒绝（避免重复写日历）；
 * 3. [CommitmentRepository.ignore] / [CommitmentRepository.delete] / [CommitmentRepository.clearAll] 的落库效果。
 *
 * 无真机的边界：日历写入成功路径需要真实日历 Provider（见 docs/m4-m5-日历与界面.md 已知限制），
 * 这里只验证到"无权限/无可用日历时不静默成功"为止，不伪造 Scheduled。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CommitmentRepositoryTest {

    private val zoneId = "Asia/Shanghai"
    private val base: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()
    private lateinit var application: Application
    private lateinit var store: CommitmentStore
    private lateinit var repository: CommitmentRepository

    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone(zoneId))
        application = RuntimeEnvironment.getApplication()
        application.deleteDatabase(DB_NAME)
        store = CommitmentStore(application)
        store.clearAll()
        repository = CommitmentRepository(application)
    }

    @After
    fun tearDown() {
        store.close()
    }

    private fun at(day: Int, hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(2026, 11, day, hour, minute)
            .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private fun commitment(
        id: String = "c-1",
        status: CommitmentStatus = CommitmentStatus.PENDING_CONFIRM,
        time: TimeExpr? = TimeExpr.window("明天下午三点", base, at(21, 15), at(21, 16), TimePrecision.HOUR, zoneId),
        needsConfirm: Boolean = false,
        extractedAtMillis: Long = base + 1_000,
    ) = Commitment(
        id = id,
        direction = CommitmentDirection.ME,
        owner = Owner.Self,
        what = "开会",
        time = time,
        evidence = Evidence(
            messageId = "m-$id",
            quote = "明天下午三点开会",
            messageReceivedAtMillis = base,
            conversationKey = "conv-1",
        ),
        confidence = 0.9f,
        needsConfirm = needsConfirm,
        status = status,
        extractedAtMillis = extractedAtMillis,
    )

    private fun seed(commitment: Commitment) {
        store.save(commitment)
    }

    private fun rawMessage(
        id: String,
        text: String = "明天下午三点开会，记得带材料",
    ) = RawMessage(
        id = id,
        sourcePackage = "com.tencent.mm",
        conversationKey = "conv-1",
        conversationTitle = "三人小组",
        sender = "张三",
        text = text,
        receivedAtMillis = base,
        capturedAtMillis = base,
        channel = IngestChannel.NOTIFICATION,
        confidence = 0.9f,
        contentComplete = true,
    )

    private fun grantCalendarPermissions() {
        shadowOf(application).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
    }

    /** 记录调用、不接触真实日历 Provider 的假网关。 */
    private class RecordingCalendarGateway(
        private val eventId: Long? = 42L,
        private val deleteSucceeds: Boolean = true,
    ) : CalendarGateway {
        val inserted = mutableListOf<CalendarEventSpec>()
        val deleted = mutableListOf<Long>()

        override fun primaryCalendarId(): Long? = 1L

        override fun insert(spec: CalendarEventSpec): Long? {
            inserted += spec
            return eventId
        }

        override fun delete(eventId: Long): Boolean {
            deleted += eventId
            return deleteSucceeds
        }
    }

    // ---- confirm：状态防护 ----

    @Test
    fun `已写入日历的承诺不能再确认`() {
        seed(commitment(id = "s-1", status = CommitmentStatus.SCHEDULED))

        val outcome = repository.confirm("s-1")

        assertTrue("应返回 Failed，实际：$outcome", outcome is ConfirmOutcome.Failed)
        assertTrue((outcome as ConfirmOutcome.Failed).message.contains("不可确认"))
        assertEquals(CommitmentStatus.SCHEDULED, store.find("s-1")?.status)
    }

    @Test
    fun `已确认的承诺不能重复确认`() {
        seed(commitment(id = "c-1", status = CommitmentStatus.CONFIRMED))

        val outcome = repository.confirm("c-1")

        assertTrue("应返回 Failed，实际：$outcome", outcome is ConfirmOutcome.Failed)
        assertEquals(CommitmentStatus.CONFIRMED, store.find("c-1")?.status)
    }

    @Test
    fun `不存在的承诺确认返回失败`() {
        assertTrue(repository.confirm("not-exist") is ConfirmOutcome.Failed)
    }

    @Test
    fun `候选状态先归一化为待确认`() {
        seed(commitment(id = "cand-1", status = CommitmentStatus.CANDIDATE, time = null))

        val outcome = repository.confirm("cand-1")

        assertEquals(ConfirmOutcome.NeedsTime, outcome)
    }

    // ---- confirm：时间不完整 ----

    @Test
    fun `没有时间的承诺要求先补时间`() {
        seed(commitment(id = "no-time", time = null))

        assertEquals(ConfirmOutcome.NeedsTime, repository.confirm("no-time"))
        assertEquals(CommitmentStatus.PENDING_CONFIRM, store.find("no-time")?.status)
    }

    @Test
    fun `模糊时间的承诺要求先补时间`() {
        seed(commitment(id = "vague", time = TimeExpr.vague("回头再说", base, zoneId)))

        assertEquals(ConfirmOutcome.NeedsTime, repository.confirm("vague"))
        assertEquals(CommitmentStatus.PENDING_CONFIRM, store.find("vague")?.status)
    }

    // ---- confirm：无日历权限 / 无可用日历 ----

    @Test
    fun `有时间窗口但无日历权限时返回需要权限且不改状态`() {
        seed(commitment(id = "meeting-1", needsConfirm = true))

        val outcome = repository.confirm("meeting-1")

        assertEquals(ConfirmOutcome.NeedsCalendarPermission, outcome)
        assertEquals(CommitmentStatus.PENDING_CONFIRM, store.find("meeting-1")?.status)
    }

    @Test
    fun `授予权限但写入失败时提示写入失败而不是缺权限`() {
        shadowOf(application).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
        seed(commitment(id = "meeting-2"))

        val outcome = repository.confirm("meeting-2")

        assertTrue("权限已具备时插入失败应报写入失败，实际：$outcome", outcome is ConfirmOutcome.Failed)
        assertTrue(
            (outcome as ConfirmOutcome.Failed).message.contains("写入系统日历失败"),
        )
        assertEquals(CommitmentStatus.PENDING_CONFIRM, store.find("meeting-2")?.status)
    }

    @Test
    fun `写入返回 null 时不会误报缺少日历权限`() {
        val gateway = RecordingCalendarGateway(eventId = null)
        val repo = CommitmentRepository(application, store, gateway)
        shadowOf(application).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
        seed(commitment(id = "write-fail"))

        val outcome = repo.confirm("write-fail")

        assertTrue("实际：$outcome", outcome is ConfirmOutcome.Failed)
        assertEquals(CommitmentStatus.PENDING_CONFIRM, store.find("write-fail")?.status)
    }

    @Test
    fun `强制确认不会绕过权限检查`() {
        seed(commitment(id = "meeting-3"))

        val outcome = repository.confirm("meeting-3", force = true)

        assertEquals(ConfirmOutcome.NeedsCalendarPermission, outcome)
        assertEquals(CommitmentStatus.PENDING_CONFIRM, store.find("meeting-3")?.status)
    }

    // ---- confirm：不写日历的分支 ----

    @Test
    fun `截止任务确认后只落库为已确认`() {
        seed(
            commitment(
                id = "deadline-1",
                time = TimeExpr.deadlineAt("周五前交", base, at(22, 0), zoneId),
            ),
        )

        val outcome = repository.confirm("deadline-1")

        assertEquals(ConfirmOutcome.ConfirmedOnly, outcome)
        assertEquals(CommitmentStatus.CONFIRMED, store.find("deadline-1")?.status)
    }

    @Test
    fun `点事件确认后只落库为已确认`() {
        seed(commitment(id = "point-1", time = TimeExpr.instant("周五15点", base, at(21, 15), zoneId)))

        val outcome = repository.confirm("point-1")

        assertEquals(ConfirmOutcome.ConfirmedOnly, outcome)
        assertEquals(CommitmentStatus.CONFIRMED, store.find("point-1")?.status)
    }

    // ---- confirm：冲突分支 ----

    @Test
    fun `与已排期承诺时间重叠时返回冲突`() {
        seed(commitment(id = "scheduled-1", status = CommitmentStatus.SCHEDULED))
        seed(commitment(id = "pending-1", extractedAtMillis = base + 2_000))

        val outcome = repository.confirm("pending-1")

        assertTrue("应返回 HasConflicts，实际：$outcome", outcome is ConfirmOutcome.HasConflicts)
        assertTrue((outcome as ConfirmOutcome.HasConflicts).conflicts.isNotEmpty())
        assertEquals(CommitmentStatus.PENDING_CONFIRM, store.find("pending-1")?.status)
    }

    @Test
    fun `时间不重叠时不会误报冲突`() {
        seed(
            commitment(
                id = "scheduled-2",
                status = CommitmentStatus.SCHEDULED,
                time = TimeExpr.window("明天上午", base, at(21, 9), at(21, 10), TimePrecision.HOUR, zoneId),
            ),
        )
        seed(commitment(id = "pending-2", extractedAtMillis = base + 2_000))

        // 15:00-16:00 与 09:00-10:00 不重叠；无权限时的期望分支是「需要权限」而不是冲突
        assertEquals(ConfirmOutcome.NeedsCalendarPermission, repository.confirm("pending-2"))
    }

    // ---- updateTime ----

    @Test
    fun `已写入日历的承诺拒绝改时间且保持原值`() {
        val original = TimeExpr.window("明天下午三点", base, at(21, 15), at(21, 16), TimePrecision.HOUR, zoneId)
        seed(commitment(id = "scheduled-3", status = CommitmentStatus.SCHEDULED, time = original))

        val changed = repository.updateTime("scheduled-3", at(22, 9), at(22, 10))

        assertFalse(changed)
        assertEquals(original, store.find("scheduled-3")?.time)
    }

    @Test
    fun `待确认承诺改时间后仍保持待确认`() {
        seed(commitment(id = "edit-1", time = TimeExpr.vague("回头再说", base, zoneId)))

        assertTrue(repository.updateTime("edit-1", at(22, 9), at(22, 10)))

        val updated = store.find("edit-1")
        assertEquals(CommitmentStatus.PENDING_CONFIRM, updated?.status)
        assertEquals(at(22, 9), updated?.time?.startMillis)
        assertEquals(at(22, 10), updated?.time?.endMillis)
        assertEquals(TimePrecision.HOUR, updated?.time?.precision)
    }

    @Test
    fun `非法时间区间或不存在 ID 都返回 false`() {
        seed(commitment(id = "edit-2"))

        assertFalse(repository.updateTime("edit-2", at(22, 9), at(22, 9)))
        assertFalse(repository.updateTime("edit-2", at(22, 10), at(22, 9)))
        assertFalse(repository.updateTime("not-exist", at(22, 9), at(22, 10)))
    }

    // ---- 抽取管线（process） ----

    @Test
    fun `抽取一批消息后落库为待确认且重复投喂幂等`() {
        val repo = CommitmentRepository(application, store, RecordingCalendarGateway())
        val message = rawMessage("m-extract-1")

        assertEquals(1, repo.processBlocking(listOf(message)))
        assertTrue(store.isProcessed("m-extract-1"))
        val saved = store.all()
        assertTrue("示例消息应至少抽取出一条承诺", saved.isNotEmpty())
        assertTrue(saved.all { it.status == CommitmentStatus.PENDING_CONFIRM })

        // 再次投喂：内存去重 + 数据库标记双保险，不再重复处理
        assertEquals(0, repo.processBlocking(listOf(message)))
        assertEquals(saved.size, store.all().size)
    }

    @Test
    fun `无法抽取承诺的消息也会标记已处理避免反复解析`() {
        val repo = CommitmentRepository(application, store, RecordingCalendarGateway())

        assertEquals(1, repo.processBlocking(listOf(rawMessage("m-chat", text = "嗯嗯"))))

        assertTrue(store.isProcessed("m-chat"))
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun `数据库中已处理的消息不会重复抽取`() {
        store.markProcessed("m-db", base)
        val repo = CommitmentRepository(application, store, RecordingCalendarGateway())

        assertEquals(0, repo.processBlocking(listOf(rawMessage("m-db"))))
    }

    @Test
    fun `并发投喂同一批消息只有一轮真正抽取`() {
        val repo = CommitmentRepository(application, store, RecordingCalendarGateway())
        val message = rawMessage("m-concurrent")

        val results = runBlocking {
            withContext(Dispatchers.IO) {
                listOf(
                    async { repo.processOnce(listOf(message)) },
                    async { repo.processOnce(listOf(message)) },
                ).awaitAll()
            }
        }

        assertEquals(listOf(0, 1), results.sorted())
        assertTrue(store.isProcessed("m-concurrent"))
        assertTrue(store.all().isNotEmpty())
    }

    // ---- 提醒重排 ----

    @Test
    fun `修改提醒提前量后重排已排期承诺的闹钟`() {
        val repo = CommitmentRepository(application, store, RecordingCalendarGateway())
        val start = System.currentTimeMillis() + 2 * 60 * 60 * 1000L
        seed(
            commitment(
                id = "remind-1",
                status = CommitmentStatus.SCHEDULED,
                time = TimeExpr.window("稍后开会", base, start, start + 3_600_000L, TimePrecision.HOUR, zoneId),
            ),
        )
        seed(commitment(id = "remind-pending", extractedAtMillis = base + 2_000))
        val alarmManager = application.getSystemService(AlarmManager::class.java)
        val shadowAlarms = shadowOf(alarmManager)

        AppPreferences(application).setReminderMinutes(30)
        assertEquals(1, repo.rescheduleRemindersBlocking())
        assertEquals(1, shadowAlarms.scheduledAlarms.size)
        assertEquals(start - 30 * 60_000L, shadowAlarms.scheduledAlarms.single().triggerAtMs)

        // 再次修改提前量：旧闹钟被取消，只保留新触发时间的一条
        AppPreferences(application).setReminderMinutes(60)
        assertEquals(1, repo.rescheduleRemindersBlocking())
        assertEquals(1, shadowAlarms.scheduledAlarms.size)
        assertEquals(start - 60 * 60_000L, shadowAlarms.scheduledAlarms.single().triggerAtMs)
    }

    @Test
    fun `冷启动补恢复只触发一次并跳过提醒时刻已过的承诺`() {
        val repo = CommitmentRepository(application, store, RecordingCalendarGateway())
        val start = System.currentTimeMillis() + 2 * 60 * 60 * 1000L
        seed(
            commitment(
                id = "restore-due",
                status = CommitmentStatus.SCHEDULED,
                time = TimeExpr.window("稍后开会", base, start, start + 3_600_000L, TimePrecision.HOUR, zoneId),
            ),
        )
        // 开始时间在未来，但「开始前 10 分钟」的提醒时刻已过：补恢复不应排这一条
        val almostStart = System.currentTimeMillis() + 5 * 60 * 1000L
        seed(
            commitment(
                id = "restore-reminder-passed",
                status = CommitmentStatus.SCHEDULED,
                time = TimeExpr.window(
                    "五分钟后开始",
                    base,
                    almostStart,
                    almostStart + 3_600_000L,
                    TimePrecision.HOUR,
                    zoneId,
                ),
            ),
        )
        val shadowAlarms = shadowOf(application.getSystemService(AlarmManager::class.java))

        assertTrue(repo.restoreRemindersOnce())
        awaitUntil("冷启动补恢复排期") { shadowAlarms.scheduledAlarms.size == 1 }
        assertEquals(start - 10 * 60_000L, shadowAlarms.scheduledAlarms.single().triggerAtMs)
        // 进程内只扫库一次：重复调用不会再次触发恢复
        assertFalse(repo.restoreRemindersOnce())
    }

    @Test
    fun `并发确认同一条承诺只写入一次日历`() = runBlocking {
        // 待确认页按钮在协程返回前仍可点击：双击会让两个 confirm 都读到 PENDING_CONFIRM。
        // 用"卡住第一次 insert"制造确定性交错：若没有实例锁，第二个调用会再写一次日历事件。
        grantCalendarPermissions()
        val insertStarted = CountDownLatch(1)
        val releaseInsert = CountDownLatch(1)
        val insertCount = AtomicInteger(0)
        val gateway = object : CalendarGateway {
            override fun primaryCalendarId(): Long? = 1L

            override fun insert(spec: CalendarEventSpec): Long? {
                insertCount.incrementAndGet()
                insertStarted.countDown()
                releaseInsert.await(2, TimeUnit.SECONDS)
                return 300L
            }

            override fun delete(eventId: Long): Boolean = true
        }
        val repo = CommitmentRepository(application, store, gateway)
        val start = System.currentTimeMillis() + 2 * 60 * 60 * 1000L
        seed(
            commitment(
                id = "race-1",
                time = TimeExpr.window("并发确认", base, start, start + 3_600_000L, TimePrecision.HOUR, zoneId),
            ),
        )

        val first = async(Dispatchers.IO) { repo.confirm("race-1") }
        assertTrue("首次确认应已进入写日历", insertStarted.await(2, TimeUnit.SECONDS))
        val second = async(Dispatchers.IO) { repo.confirm("race-1") }
        // 让第二个调用到达仓储（有锁时必须阻塞等待，而不是并发插入）
        Thread.sleep(150)
        releaseInsert.countDown()
        val outcomes = listOf(first.await(), second.await())

        assertEquals("只应写入一次系统日历事件，实际结果：$outcomes", 1, insertCount.get())
        assertEquals(1, outcomes.count { it == ConfirmOutcome.Scheduled })
        assertEquals(CommitmentStatus.SCHEDULED, store.find("race-1")?.status)
    }

    @Test
    fun `抽取异常不会让处理协程崩溃且会记录日志`() {
        // 任意聊天文本都可能触发规则抽取器的未预期异常：生产路径必须兜住，不能让 IO 协程崩溃。
        val failingPipeline = cn.edu.csu.loogic.core.commitment.assembly.AssemblyPipeline(
            zoneResolver = cn.edu.csu.loogic.core.commitment.assembly.ZoneResolver { "Asia/Shanghai" },
            extractor = cn.edu.csu.loogic.core.commitment.assembly.BindingExtractor {
                throw IllegalStateException("模拟抽取器内部错误")
            },
        )
        val repo = CommitmentRepository(application, store, RecordingCalendarGateway(), pipeline = failingPipeline)
        org.robolectric.shadows.ShadowLog.clear()

        repo.process(listOf(rawMessage("m-fail")))

        awaitUntil("异常被捕获并记录") {
            org.robolectric.shadows.ShadowLog.getLogsForTag("LoogicCommitment").any {
                it.msg.contains("承诺抽取失败") && it.msg.contains("IllegalStateException")
            }
        }
        assertTrue("抽取异常不应写入待确认承诺", store.all().isEmpty())
    }

    @Test
    fun `进程内消息去重缓存有上限`() {
        val repo = CommitmentRepository(application, store, RecordingCalendarGateway(), seenCacheLimit = 2)

        assertEquals(1, repo.processBlocking(listOf(rawMessage("m-lru-1", text = "嗯嗯"))))
        assertEquals(1, repo.processBlocking(listOf(rawMessage("m-lru-2", text = "嗯嗯"))))
        assertEquals(1, repo.processBlocking(listOf(rawMessage("m-lru-3", text = "嗯嗯"))))

        assertEquals(2, repo.seenCacheSize())
    }

    // ---- 状态流发布 ----

    @Test
    fun `refresh 发布承诺与已排期日历事件`() {
        val repo = CommitmentRepository(application, store, RecordingCalendarGateway())
        seed(commitment(id = "pending-x", extractedAtMillis = base + 2_000))
        seed(commitment(id = "scheduled-x", status = CommitmentStatus.SCHEDULED, extractedAtMillis = base + 3_000))

        repo.refresh()

        awaitUntil("承诺发布") { repo.commitments.value.size == 2 }
        awaitUntil("日历事件发布") { repo.calendarEvents.value.size == 1 }
        val event = repo.calendarEvents.value.single()
        assertEquals("scheduled-x", event.commitmentId)
        assertEquals(at(21, 15), event.startMillis)
        assertEquals(at(21, 16), event.endMillis)
        assertEquals(at(21, 15) - 10 * 60_000L, event.reminderAtMillis)
    }

    private fun awaitUntil(label: String, timeoutMillis: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("等待超时：$label")
    }

    // ---- ignore / delete / clearAll ----

    @Test
    fun `忽略待确认承诺会落库为已忽略`() {
        seed(commitment(id = "ignore-1"))

        repository.ignore("ignore-1")

        assertEquals(CommitmentStatus.IGNORED, store.find("ignore-1")?.status)
    }

    @Test
    fun `删除承诺会移除本地记录`() {
        seed(commitment(id = "del-1"))

        assertEquals(DeleteOutcome.Deleted, repository.delete("del-1"))
        assertNull(store.find("del-1"))
        // 已删除后再删返回 NotFound，UI 据此提示「未找到」
        assertEquals(DeleteOutcome.NotFound, repository.delete("del-1"))
    }

    @Test
    fun `日历事件删除失败时返回需手动清理但本地记录仍删除`() {
        // 典型场景：用户撤销日历权限后，gateway.delete 返回 false（系统拒绝）
        val gateway = RecordingCalendarGateway(deleteSucceeds = false)
        val repo = CommitmentRepository(application, store, gateway)
        seed(commitment(id = "del-orphan", status = CommitmentStatus.SCHEDULED))
        store.setCalendarEventId("del-orphan", 77L)

        val outcome = repo.delete("del-orphan")

        assertEquals(DeleteOutcome.CalendarEventNotRemoved, outcome)
        assertEquals("仍应尝试删除对应系统日历事件", listOf(77L), gateway.deleted)
        assertNull("本地记录仍按用户意愿删除", store.find("del-orphan"))
    }

    @Test
    fun `清空会删除全部承诺处理标记与系统日历事件`() {
        val gateway = RecordingCalendarGateway()
        val repo = CommitmentRepository(application, store, gateway)
        seed(commitment(id = "clear-1", status = CommitmentStatus.SCHEDULED))
        seed(commitment(id = "clear-2", status = CommitmentStatus.SCHEDULED, extractedAtMillis = base + 2_000))
        store.setCalendarEventId("clear-1", 51L)
        store.setCalendarEventId("clear-2", 52L)
        store.markProcessed("m-clear", base)
        assertNotNull(store.find("clear-1"))

        repo.clearAll()

        assertTrue(store.all().isEmpty())
        assertFalse(store.isProcessed("m-clear"))
        assertEquals(listOf(51L, 52L), gateway.deleted.sorted())
    }

    // ---- 日历写入成功路径（注入假网关，不依赖真实日历 Provider） ----

    @Test
    fun `授予权限且日历可用时确认会写入日历并标记已排期`() {
        grantCalendarPermissions()
        val gateway = RecordingCalendarGateway(eventId = 100L)
        val repo = CommitmentRepository(application, store, gateway)
        val start = System.currentTimeMillis() + 2 * 60 * 60 * 1000L
        val end = start + 60 * 60 * 1000L
        seed(
            commitment(
                id = "meeting-ok",
                time = TimeExpr.window("稍后开会", base, start, end, TimePrecision.HOUR, zoneId),
            ),
        )

        val outcome = repo.confirm("meeting-ok")

        assertEquals(ConfirmOutcome.Scheduled, outcome)
        assertEquals(1, gateway.inserted.size)
        assertEquals("meeting-ok", gateway.inserted.single().commitmentId)
        assertEquals(100L, store.calendarEventId("meeting-ok"))
        assertEquals(CommitmentStatus.SCHEDULED, store.find("meeting-ok")?.status)
    }

    @Test
    fun `强制确认跳过冲突检查并写入日历`() {
        grantCalendarPermissions()
        val gateway = RecordingCalendarGateway(eventId = 200L)
        val repo = CommitmentRepository(application, store, gateway)
        seed(commitment(id = "scheduled-x", status = CommitmentStatus.SCHEDULED))
        seed(commitment(id = "pending-x", extractedAtMillis = base + 2_000))

        val outcome = repo.confirm("pending-x", force = true)

        assertEquals(ConfirmOutcome.Scheduled, outcome)
        assertEquals(1, gateway.inserted.size)
        assertEquals(200L, store.calendarEventId("pending-x"))
        assertEquals(CommitmentStatus.SCHEDULED, store.find("pending-x")?.status)
    }

    @Test
    fun `删除已排期承诺会删除对应的系统日历事件`() {
        val gateway = RecordingCalendarGateway()
        val repo = CommitmentRepository(application, store, gateway)
        seed(commitment(id = "del-cal", status = CommitmentStatus.SCHEDULED))
        store.setCalendarEventId("del-cal", 42L)

        assertEquals(DeleteOutcome.Deleted, repo.delete("del-cal"))

        assertEquals(listOf(42L), gateway.deleted)
        assertNull(store.find("del-cal"))
    }

    @Test
    fun `过旧的已处理标记会按保留期清理`() {
        val now = 1_800_000_000_000L
        val retention = CommitmentRepository.PROCESSED_MARK_RETENTION_MILLIS
        store.markProcessed("old-mark", now - retention - 1)
        store.markProcessed("new-mark", now - 1_000)

        val removed = repository.purgeStaleProcessedMarksBlocking(now)

        assertEquals(1, removed)
        assertFalse(store.isProcessed("old-mark"))
        assertTrue("保留期内标记必须保留", store.isProcessed("new-mark"))
    }

    @Test
    fun `刷新时也会清理过旧的已处理标记`() {
        val retention = CommitmentRepository.PROCESSED_MARK_RETENTION_MILLIS
        val now = System.currentTimeMillis()
        store.markProcessed("old-refresh", now - retention - 60_000L)
        store.markProcessed("kept-refresh", now - 1_000L)

        repository.refresh()

        awaitUntil("刷新后旧标记被清理") { !store.isProcessed("old-refresh") }
        assertTrue("保留期内标记必须保留", store.isProcessed("kept-refresh"))
    }

    @Test
    fun `系统日历查询异常时确认流程不崩溃`() {
        val gateway = RecordingCalendarGateway()
        val repo = CommitmentRepository(application, store, gateway)
        seed(commitment(id = "resilient", extractedAtMillis = base + 9_000))
        // 系统日历 Provider 崩溃（部分 ROM 会如此）：冲突检查失败不应阻断确认写入
        FakeCalendarProvider.install().apply { throwOnInstancesQuery = true }
        shadowOf(application).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )

        val outcome = repo.confirm("resilient")

        assertEquals(ConfirmOutcome.Scheduled, outcome)
        assertEquals(1, gateway.inserted.size)
        assertEquals(CommitmentStatus.SCHEDULED, store.find("resilient")?.status)
    }

    private companion object {
        const val DB_NAME = "loogic_commitments.db"
    }
}
