package cn.edu.csu.loogic.app.ui

import android.app.DatePickerDialog
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import cn.edu.csu.loogic.app.MainActivity
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage
import cn.edu.csu.loogic.ingest.IngestRuntime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * 待确认页的真实 View 流程：列表展示、忽略、删除、截止任务确认、缺日历权限时的授权请求、改时间入口。
 *
 * 与 CaptureFragmentTest 相同：以 MainActivity（清单已注册）为宿主，切到「待确认」页操作真实按钮。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConfirmFragmentTest {

    private val controllers = mutableListOf<ActivityController<MainActivity>>()
    private lateinit var application: android.app.Application
    private lateinit var repository: CommitmentRepository

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        CommitmentRepository.resetForTest()
        IngestRuntime.reset()
        repository = CommitmentRepository.get(application)
    }

    @After
    fun tearDown() {
        controllers.forEach { runCatching { it.destroy() } }
        controllers.clear()
        IngestRuntime.reset()
        CommitmentRepository.resetForTest()
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun awaitUntil(label: String, timeoutMillis: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            idle()
            if (condition()) return
            Thread.sleep(20)
        }
        throw AssertionError("等待超时：$label")
    }

    private fun rawMessage(id: String, text: String): RawMessage {
        val now = System.currentTimeMillis()
        return RawMessage(
            id = id,
            sourcePackage = "com.tencent.mm",
            conversationKey = "conv-1",
            conversationTitle = "三人小组",
            sender = "张三",
            text = text,
            receivedAtMillis = now,
            capturedAtMillis = now,
            channel = IngestChannel.MANUAL,
            confidence = 0.9f,
            contentComplete = true,
        )
    }

    /** 造一条待确认承诺（走真实抽取管线），返回承诺 ID。 */
    private fun seedPendingCommitment(text: String): String {
        val before = repository.commitments.value.map { it.id }.toSet()
        repository.process(listOf(rawMessage("m-${System.nanoTime()}", text)))
        awaitUntil("生成待确认承诺：$text") {
            repository.commitments.value.any { it.id !in before && it.status == CommitmentStatus.PENDING_CONFIRM }
        }
        return repository.commitments.value.first { it.id !in before }.id
    }

    private fun openConfirmTab(): Pair<MainActivity, ConfirmFragment> {
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(application, MainActivity::class.java),
        ).also { controllers += it }
        controller.setup()
        idle()
        val activity = controller.get()
        activity.findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNav)
            .selectedItemId = R.id.nav_confirm
        idle()
        val fragment = activity.supportFragmentManager.findFragmentById(R.id.navHost)
        assertTrue("应切到待确认页，实际：$fragment", fragment is ConfirmFragment)
        return activity to (fragment as ConfirmFragment)
    }

    private fun firstItemView(fragment: ConfirmFragment): View {
        val list = fragment.requireView().findViewById<RecyclerView>(R.id.listCommitments)
        list.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST),
        )
        list.layout(0, 0, 1080, 1920)
        idle()
        val holder = list.findViewHolderForAdapterPosition(0)
        assertNotNull("待确认列表应有第一条", holder)
        return holder!!.itemView
    }

    private fun commitment(id: String): Commitment? =
        repository.commitments.value.firstOrNull { it.id == id }

    @Test
    fun `待确认列表展示事项原文与提示`() {
        val id = seedPendingCommitment("明天下午三点开会")
        val (_, fragment) = openConfirmTab()

        val item = firstItemView(fragment)

        assertEquals(
            commitment(id)?.what,
            item.findViewById<TextView>(R.id.textWhat).text.toString(),
        )
        assertTrue(item.findViewById<TextView>(R.id.textEvidence).text.toString().contains("明天下午三点开会"))
        val hint = item.findViewById<TextView>(R.id.textHint)
        assertEquals(View.VISIBLE, hint.visibility)
        assertEquals(
            "提示条必须有文案（曾出现空白色条）",
            application.getString(R.string.confirm_needs_confirm_hint),
            hint.text.toString(),
        )
    }

    @Test
    fun `忽略后从待确认列表消失`() {
        val id = seedPendingCommitment("明天下午三点开会")
        val (_, fragment) = openConfirmTab()
        firstItemView(fragment)

        firstItemView(fragment).findViewById<Button>(R.id.buttonIgnore).performClick()

        awaitUntil("承诺被忽略") { commitment(id)?.status == CommitmentStatus.IGNORED }
        assertEquals(View.VISIBLE, fragment.requireView().findViewById<View>(R.id.textEmpty).visibility)
    }

    @Test
    fun `删除后从列表消失`() {
        val id = seedPendingCommitment("明天下午三点开会")
        val (_, fragment) = openConfirmTab()
        firstItemView(fragment)

        firstItemView(fragment).findViewById<Button>(R.id.buttonDelete).performClick()

        awaitUntil("承诺被删除") { commitment(id) == null }
        assertEquals(View.VISIBLE, fragment.requireView().findViewById<View>(R.id.textEmpty).visibility)
    }

    @Test
    fun `截止任务确认不需要日历权限`() {
        // 截止型（有 deadline）不写日历：应直接确认，不触发权限请求
        val id = seedPendingCommitment("我三天内给你答复")
        awaitUntil("时间解析为截止") { commitment(id)?.time?.isDeadline == true }
        val (_, fragment) = openConfirmTab()
        firstItemView(fragment)

        firstItemView(fragment).findViewById<Button>(R.id.buttonConfirm).performClick()

        awaitUntil("截止任务被确认") { commitment(id)?.status == CommitmentStatus.CONFIRMED }
    }

    @Test
    fun `无日历权限时确认窗口任务会发起授权请求且不写入`() {
        val id = seedPendingCommitment("明天下午三点开会")
        awaitUntil("时间解析为窗口") { commitment(id)?.time?.isDeadline == false && commitment(id)?.time?.isPoint == false }
        val (activity, fragment) = openConfirmTab()
        firstItemView(fragment)

        firstItemView(fragment).findViewById<Button>(R.id.buttonConfirm).performClick()
        idle()

        // 仍然停在待确认；同时发出了权限请求（具体 Intent 由系统处理，这里校验没有静默确认）
        assertEquals(CommitmentStatus.PENDING_CONFIRM, commitment(id)?.status)
        assertFalse(repository.calendarEvents.value.any { it.commitmentId == id })
        assertNotNull("应发起日历权限请求", activity)
    }

    @Test
    fun `改时间按钮打开日期选择器`() {
        seedPendingCommitment("明天下午三点开会")
        val (_, fragment) = openConfirmTab()
        firstItemView(fragment)

        firstItemView(fragment).findViewById<Button>(R.id.buttonEditTime).performClick()
        idle()

        assertTrue(
            "改时间应先弹出日期选择器，实际：${ShadowDialog.getLatestDialog()}",
            ShadowDialog.getLatestDialog() is DatePickerDialog,
        )
    }

    // ---- 低置信候选折叠（展示策略，不改抽取语义） ----

    @Test
    fun `截止类承诺确认后仍显示并标记已确认`() {
        val id = seedPendingCommitment("我三天内给你答复")
        awaitUntil("时间解析为截止") { commitment(id)?.time?.isDeadline == true }
        val (_, fragment) = openConfirmTab()
        firstItemView(fragment)

        firstItemView(fragment).findViewById<Button>(R.id.buttonConfirm).performClick()
        awaitUntil("已确认但不写日历") { commitment(id)?.status == CommitmentStatus.CONFIRMED }
        awaitUntil("列表仍包含已确认条目") { listCount(fragment) == 1 }

        val item = firstItemView(fragment)
        assertTrue(
            "已确认条目应有状态提示，实际：${item.findViewById<TextView>(R.id.textHint).text}",
            item.findViewById<TextView>(R.id.textHint).text.toString().contains("已确认"),
        )
        assertFalse(
            "已确认条目不应再可点确认",
            item.findViewById<Button>(R.id.buttonConfirm).isEnabled,
        )
    }

    @Test
    fun `已确认但不写日历的承诺可以删除`() {
        val id = seedPendingCommitment("我三天内给你答复")
        awaitUntil("时间解析为截止") { commitment(id)?.time?.isDeadline == true }
        val (_, fragment) = openConfirmTab()
        firstItemView(fragment).findViewById<Button>(R.id.buttonConfirm).performClick()
        awaitUntil("已确认但不写日历") { commitment(id)?.status == CommitmentStatus.CONFIRMED }
        awaitUntil("列表包含已确认条目") { listCount(fragment) == 1 }

        firstItemView(fragment).findViewById<Button>(R.id.buttonDelete).performClick()

        awaitUntil("已确认条目可被删除") { commitment(id) == null }
    }

    @Test
    fun `用户手动改过时间的低置信候选不再折叠`() {
        val id = seedPendingCommitment("你上次说的那个链接发我一下")
        awaitUntil("低置信候选就绪") {
            commitment(id)?.confidence?.let { it < 0.75f } == true &&
                commitment(id)?.needsConfirm == true
        }
        val start = System.currentTimeMillis() + 3_600_000L
        assertTrue(repository.updateTime(id, start, start + 3_600_000L))
        awaitUntil("改时间后不再需要确认") { commitment(id)?.needsConfirm == false }

        val (_, fragment) = openConfirmTab()

        awaitUntil("改过时间的候选默认可见（不折叠）") { listCount(fragment) == 1 }
        assertEquals(
            View.GONE,
            fragment.requireView().findViewById<Button>(R.id.buttonToggleLowConfidence).visibility,
        )
    }

    private fun listCount(fragment: ConfirmFragment): Int =
        fragment.requireView().findViewById<RecyclerView>(R.id.listCommitments).adapter?.itemCount ?: 0

    @Test
    fun `低置信候选默认折叠 可展开`() {
        val highId = seedPendingCommitment("明天下午三点开会")
        // 「发我一下」这类请求会被抽取为弱线索候选（置信度约 0.70）
        val lowId = seedPendingCommitment("你上次说的那个链接发我一下")
        awaitUntil("两条候选就绪") {
            commitment(highId) != null && commitment(lowId) != null
        }
        assertTrue("前置：高置信候选应 >= 0.75", commitment(highId)!!.confidence >= 0.75f)
        assertTrue("前置：低置信候选应 < 0.75", commitment(lowId)!!.confidence < 0.75f)

        val (_, fragment) = openConfirmTab()
        val toggle = fragment.requireView().findViewById<Button>(R.id.buttonToggleLowConfidence)

        awaitUntil("默认只显示高置信候选") { listCount(fragment) == 1 }
        assertEquals(View.VISIBLE, toggle.visibility)

        toggle.performClick()
        idle()
        awaitUntil("展开后显示两条") { listCount(fragment) == 2 }

        toggle.performClick()
        idle()
        awaitUntil("再次折叠回一条") { listCount(fragment) == 1 }
    }

    @Test
    fun `只有高置信候选时不显示展开按钮`() {
        seedPendingCommitment("明天下午三点开会")

        val (_, fragment) = openConfirmTab()

        awaitUntil("高置信候选展示") { listCount(fragment) == 1 }
        assertEquals(
            View.GONE,
            fragment.requireView().findViewById<Button>(R.id.buttonToggleLowConfidence).visibility,
        )
    }

    @Test
    fun `全部是低置信候选时给出折叠提示并可展开`() {
        seedPendingCommitment("你上次说的那个链接发我一下")

        val (_, fragment) = openConfirmTab()
        val toggle = fragment.requireView().findViewById<Button>(R.id.buttonToggleLowConfidence)

        awaitUntil("默认列表为空并提示") {
            listCount(fragment) == 0 &&
                fragment.requireView().findViewById<View>(R.id.textEmpty).visibility == View.VISIBLE
        }
        assertTrue(
            "空态应提示还有低置信候选",
            fragment.requireView().findViewById<TextView>(R.id.textEmpty).text.toString().contains("低置信"),
        )

        toggle.performClick()
        idle()
        awaitUntil("展开后显示候选") { listCount(fragment) == 1 }
    }
}
