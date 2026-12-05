package cn.edu.csu.loogic.app.ui

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.RecyclerView
import cn.edu.csu.loogic.app.MainActivity
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.app.calendar.CalendarPermissions
import cn.edu.csu.loogic.app.data.AppPreferences
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.TimePrecision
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
import org.robolectric.shadows.ShadowToast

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

        // 仍然停在待确认；同时确实发出了日历权限请求（不再只依赖"没静默确认"的弱断言）
        assertEquals(CommitmentStatus.PENDING_CONFIRM, commitment(id)?.status)
        assertFalse(repository.calendarEvents.value.any { it.commitmentId == id })
        val request = shadowOf(activity).lastRequestedPermission
        assertNotNull("窗口任务应发起日历权限请求", request)
        assertTrue(
            "应请求写日历权限，实际：${request!!.requestedPermissions.toList()}",
            request.requestedPermissions.contains(Manifest.permission.WRITE_CALENDAR),
        )
    }

    @Test
    fun `时间未定的候选点确认不请求日历权限而提示补充时间`() {
        // 无时间候选（低置信、needsConfirm）：确认结果应为 NeedsTime，而不是先弹日历权限框
        val id = seedPendingCommitment("你上次说的那个链接发我一下")
        awaitUntil("无时间候选就绪") {
            commitment(id)?.time == null && commitment(id)?.needsConfirm == true
        }
        val (activity, fragment) = openConfirmTab()
        awaitUntil("低置信候选默认折叠") { listCount(fragment) == 0 }
        fragment.requireView().findViewById<Button>(R.id.buttonToggleLowConfidence).performClick()
        idle()
        awaitUntil("展开低置信候选") { listCount(fragment) == 1 }

        firstItemView(fragment).findViewById<Button>(R.id.buttonConfirm).performClick()
        idle()

        // 注意：MainActivity 启动时可能先请求 POST_NOTIFICATIONS，这里只断言"没有请求日历权限"
        val request = shadowOf(activity).lastRequestedPermission
        assertFalse(
            "时间未定不应先弹日历权限，实际：${request?.requestedPermissions?.toList()}",
            request?.requestedPermissions?.any {
                it == Manifest.permission.READ_CALENDAR || it == Manifest.permission.WRITE_CALENDAR
            } == true,
        )
        assertEquals(CommitmentStatus.PENDING_CONFIRM, commitment(id)?.status)
        // 仓储层确认是异步的（IO 线程），等提示出来再断言
        awaitUntil("提示补充时间") {
            ShadowToast.getTextOfLatestToast() == application.getString(R.string.confirm_needs_time)
        }
    }

    @Test
    fun `日历权限被永久拒绝后弹出设置引导并能打开系统设置`() {
        val (activity, fragment) = openConfirmTab()
        // Robolectric 默认 shouldShowRequestPermissionRationale=false，等价于"系统不再弹授权框"
        fragment.onCalendarPermissionDenied()
        idle()

        val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
        assertNotNull("永久拒绝后应弹出设置引导，实际：${ShadowDialog.getLatestDialog()}", dialog)
        assertTrue(dialog!!.isShowing)

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idle()
        assertEquals(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            shadowOf(activity).nextStartedActivity?.action,
        )
    }

    @Test
    fun `日历权限仍可再次弹框时只提示不引导设置`() {
        val (_, fragment) = openConfirmTab()
        // 模拟系统仍愿意展示权限说明（可以再次发起请求）→ 不应弹设置引导
        val packageManager = application.packageManager
        CalendarPermissions.REQUIRED.forEach { permission ->
            shadowOf(packageManager).setShouldShowRequestPermissionRationale(permission, true)
        }

        fragment.onCalendarPermissionDenied()
        idle()

        assertTrue(
            "仍可弹授权框时不应弹设置引导",
            ShadowDialog.getLatestDialog() == null,
        )
        assertEquals(
            application.getString(R.string.confirm_need_calendar_permission),
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    fun `改时间选全天会吸附到解析时区的当地自然日`() {
        // 解析时区覆盖为 UTC：选「全天」应得到 UTC 当地自然日 00:00→次日 00:00，且精度为 DAY
        AppPreferences(application).setUserTimeZone("UTC")
        val id = seedPendingCommitment("明天下午三点开会")
        awaitUntil("时间解析为窗口") { commitment(id)?.time?.isDeadline == false }
        val (_, fragment) = openConfirmTab()
        firstItemView(fragment)

        firstItemView(fragment).findViewById<Button>(R.id.buttonEditTime).performClick()
        idle()
        val dateDialog = ShadowDialog.getLatestDialog() as DatePickerDialog
        dateDialog.datePicker.updateDate(2026, 7, 1)
        dateDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idle()
        val timeDialog = ShadowDialog.getLatestDialog() as TimePickerDialog
        timeDialog.updateTime(15, 0)
        timeDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idle()
        val durationDialog = ShadowDialog.getLatestDialog() as AlertDialog
        durationDialog.listView.performItemClick(null, 4, 4L)
        idle()

        awaitUntil("全天区间写入") {
            val time = commitment(id)?.time
            time?.precision == TimePrecision.DAY &&
                time.startMillis == java.time.Instant.parse("2026-08-01T00:00:00Z").toEpochMilli() &&
                time.endMillis == java.time.Instant.parse("2026-08-02T00:00:00Z").toEpochMilli()
        }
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
