package cn.edu.csu.loogic.app.data

import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentDirection
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.Evidence
import cn.edu.csu.loogic.core.commitment.Owner
import cn.edu.csu.loogic.core.commitment.TimeExpr
import cn.edu.csu.loogic.core.commitment.TimePrecision
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 仓储层持久化（SQLite）的真实读写测试。
 *
 * 此前仓储层完全没有测试（P2 技术债），Robolectric 提供 JVM 内的 Android 运行时，
 * 不需要真机即可验证建表、字段映射与 CRUD 语义。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CommitmentStoreTest {

    private val zoneId = "Asia/Shanghai"
    private val base: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()
    private lateinit var store: CommitmentStore

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(DB_NAME)
        store = CommitmentStore(context)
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
        owner: Owner = Owner.Self,
        needsConfirm: Boolean = false,
        what: String = "开会",
        extractedAtMillis: Long = base + 1_000,
        condition: String? = null,
        place: String? = null,
    ) = Commitment(
        id = id,
        direction = CommitmentDirection.ME,
        owner = owner,
        what = what,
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
        condition = condition,
        place = place,
    )

    @Test
    fun `承诺全字段可完整往返`() {
        val original = commitment(
            needsConfirm = true,
            condition = "如果老师同意",
            place = "图书馆",
            owner = Owner.Person("张三", "wx:zhangsan"),
        )

        assertTrue(store.save(original))

        assertEquals(original, store.find("c-1"))
    }

    @Test
    fun `五种时间形态都能往返`() {
        val variants = listOf(
            TimeExpr.vague("回头再说", base, zoneId),
            TimeExpr.instant("周五15点", base, at(21, 15), zoneId),
            TimeExpr.deadlineAt("周五前交", base, at(22, 0), zoneId),
            TimeExpr.deadlineWindow("这周内交", base, at(21, 0), at(23, 0), zoneId),
            TimeExpr.dayWindow("周五全天", base, at(21, 0), zoneId),
        )

        variants.forEachIndexed { index, time ->
            val id = "v-$index"
            store.save(commitment(id = id, time = time, extractedAtMillis = base + index))
            assertEquals("时间形态 $index 往返不一致", time, store.find(id)?.time)
        }
    }

    @Test
    fun `责任人的四种形态都能往返`() {
        val owners = listOf(
            Owner.Self,
            Owner.Person("李四", null),
            Owner.Person("王五", "wx:wangwu"),
            Owner.Group("学习小组", 5),
            Owner.Group("宿舍群", null),
            Owner.Unknown,
        )

        owners.forEachIndexed { index, owner ->
            val id = "o-$index"
            store.save(commitment(id = id, owner = owner, extractedAtMillis = base + index))
            assertEquals("责任人形态 $index 往返不一致", owner, store.find(id)?.owner)
        }
    }

    @Test
    fun `再次保存同一 ID 不新增记录并更新字段`() {
        assertTrue(store.save(commitment()))
        assertFalse(store.save(commitment(what = "改后的会议")))
        assertEquals("改后的会议", store.find("c-1")?.what)
        assertEquals(1, store.all().size)
    }

    @Test
    fun `更新时保留已写入的日历事件 ID`() {
        store.save(commitment())
        assertNull(store.calendarEventId("c-1"))

        store.setCalendarEventId("c-1", 42L)
        store.save(commitment(what = "改后的会议"))

        assertEquals(42L, store.calendarEventId("c-1"))
    }

    @Test
    fun `all 按抽取时间倒序返回`() {
        store.save(commitment(id = "a", extractedAtMillis = base + 1))
        store.save(commitment(id = "c", extractedAtMillis = base + 3))
        store.save(commitment(id = "b", extractedAtMillis = base + 2))

        assertEquals(listOf("c", "b", "a"), store.all().map { it.id })
    }

    @Test
    fun `消息处理标记可写入并查询`() {
        assertFalse(store.isProcessed("m-1"))

        store.markProcessed("m-1", base)

        assertTrue(store.isProcessed("m-1"))
    }

    @Test
    fun `过旧的已处理标记可批量清理`() {
        val cutoff = base
        store.markProcessed("old", base - 1)
        store.markProcessed("kept", base)

        val removed = store.purgeProcessedBefore(cutoff)

        assertEquals(1, removed)
        assertFalse(store.isProcessed("old"))
        assertTrue(store.isProcessed("kept"))
        assertEquals("等于 cutoff 的标记保留，再清理应为 0", 0, store.purgeProcessedBefore(cutoff))
    }

    @Test
    fun `删除与清空都会真正落库`() {
        store.save(commitment(id = "a"))
        store.save(commitment(id = "b", extractedAtMillis = base + 2))
        store.markProcessed("m-1", base)

        store.delete("a")
        assertNull(store.find("a"))
        assertEquals(1, store.all().size)

        store.clearAll()
        assertTrue(store.all().isEmpty())
        assertFalse(store.isProcessed("m-1"))
    }

    @Test
    fun `查询不存在的记录返回 null`() {
        assertNull(store.find("not-exist"))
        assertEquals(emptyList<Commitment>(), store.all())
    }

    @Test
    fun `数据库升级未写迁移时拒绝删表重建`() {
        store.save(commitment())

        val error = runCatching { store.onUpgrade(store.writableDatabase, 1, 2) }.exceptionOrNull()

        assertTrue("升级必须抛错而不是静默删表：$error", error is IllegalStateException)
        // 抛错后数据仍在，说明没有执行删表
        assertEquals(1, store.all().size)
    }

    private companion object {
        /** 与 CommitmentStore.DB_NAME 一致；该常量是 private，测试用字面量复用同一数据库。 */
        const val DB_NAME = "loogic_commitments.db"
    }
}
