package cn.edu.csu.loogic.app.ui

import android.Manifest
import android.app.Application
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.edu.csu.loogic.app.MainActivity
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.app.calendar.FakeCalendarProvider
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.TimePrecision
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage
import cn.edu.csu.loogic.ingest.IngestRuntime
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.After
import org.junit.Assert.assertEquals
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
 * 日历页真实 View 流程：空态、已排期事件展示、删除确认、日历权限横幅。
 *
 * 用 [FakeCalendarProvider] 冒充系统日历，使「确认写日历」在 JVM 内可走通；
 * 真实系统日历的权限弹窗与写入行为仍需真机。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CalendarFragmentTest {

    private val controllers = mutableListOf<ActivityController<MainActivity>>()
    private lateinit var application: Application
    private lateinit var repository: CommitmentRepository
    private lateinit var provider: FakeCalendarProvider

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        CommitmentRepository.resetForTest()
        IngestRuntime.reset()
        provider = FakeCalendarProvider.install()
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

    private fun grantCalendarPermissions() {
        shadowOf(application).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
    }

    private fun rawMessage(text: String): RawMessage {
        val now = System.currentTimeMillis()
        return RawMessage(
            id = "m-${System.nanoTime()}",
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

    /** 走真实「抽取 → 确认写日历」链路造一条已排期承诺，返回承诺 ID。 */
    private fun seedScheduledCommitment(text: String = "明天下午三点开会"): String {
        grantCalendarPermissions()
        repository.process(listOf(rawMessage(text)))
        awaitUntil("生成待确认承诺") {
            repository.commitments.value.any { it.status == CommitmentStatus.PENDING_CONFIRM }
        }
        val id = repository.commitments.value.first { it.status == CommitmentStatus.PENDING_CONFIRM }.id
        repository.confirm(id)
        awaitUntil("承诺已排期并发布日历事件") {
            repository.calendarEvents.value.any { it.commitmentId == id }
        }
        return id
    }

    private fun openCalendarTab(): Pair<MainActivity, CalendarFragment> {
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(application, MainActivity::class.java),
        ).also { controllers += it }
        controller.setup()
        idle()
        val activity = controller.get()
        activity.findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_calendar
        idle()
        val fragment = activity.supportFragmentManager.findFragmentById(R.id.navHost)
        assertTrue("应切到日历页，实际：$fragment", fragment is CalendarFragment)
        return activity to (fragment as CalendarFragment)
    }

    private fun firstItemView(fragment: CalendarFragment): View {
        val list = fragment.requireView().findViewById<RecyclerView>(R.id.listEvents)
        list.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST),
        )
        list.layout(0, 0, 1080, 1920)
        idle()
        val holder = list.findViewHolderForAdapterPosition(0)
        assertNotNull("日历列表应有第一条", holder)
        return holder!!.itemView
    }

    @Test
    fun `全天承诺在日历列表显示全天而不是零点起止`() {
        grantCalendarPermissions()
        repository.process(listOf(rawMessage("我明天开会")))
        awaitUntil("生成待确认承诺") {
            repository.commitments.value.any { it.status == CommitmentStatus.PENDING_CONFIRM }
        }
        val id = repository.commitments.value.first { it.status == CommitmentStatus.PENDING_CONFIRM }.id
        awaitUntil("时间解析为全天窗口") {
            repository.commitments.value.first { it.id == id }.time?.precision == TimePrecision.DAY
        }
        repository.confirm(id)
        awaitUntil("已写入日历") { repository.calendarEvents.value.any { it.commitmentId == id } }

        val (_, fragment) = openCalendarTab()
        val item = firstItemView(fragment)

        val range = item.findViewById<TextView>(R.id.textRange).text.toString()
        assertTrue("全天承诺应显示「全天」而不是 00:00 起止，实际：$range", range.contains("全天"))
    }

    @Test
    fun `没有已排期承诺时显示空态`() {
        val (_, fragment) = openCalendarTab()

        assertEquals(View.VISIBLE, fragment.requireView().findViewById<View>(R.id.textEmpty).visibility)
    }

    @Test
    fun `已排期承诺展示标题与时间`() {
        val id = seedScheduledCommitment()
        val (_, fragment) = openCalendarTab()

        val item = firstItemView(fragment)

        assertEquals(
            repository.commitments.value.first { it.id == id }.what,
            item.findViewById<TextView>(R.id.textTitle).text.toString(),
        )
        assertTrue(item.findViewById<TextView>(R.id.textRange).text.toString().contains("—"))
        assertEquals(View.GONE, fragment.requireView().findViewById<View>(R.id.textEmpty).visibility)
    }

    @Test
    fun `删除已排期承诺需确认并同步移除`() {
        val id = seedScheduledCommitment()
        val (_, fragment) = openCalendarTab()
        firstItemView(fragment)

        firstItemView(fragment).findViewById<Button>(R.id.buttonDeleteEvent).performClick()
        idle()
        val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
        assertNotNull("删除前必须确认", dialog)
        dialog!!.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idle()

        awaitUntil("本地记录与日历事件都移除") {
            repository.commitments.value.none { it.id == id } &&
                repository.calendarEvents.value.none { it.commitmentId == id }
        }
        // 列表渲染在 StateFlow 收集回调里，可能与上面的仓库状态断言差一帧：同样轮询等待。
        awaitUntil("列表清空后显示空状态") {
            fragment.requireView().findViewById<View>(R.id.textEmpty).visibility == View.VISIBLE
        }
    }

    @Test
    fun `系统日历事件删除失败时本地仍删除并提示手动清理`() {
        val id = seedScheduledCommitment()
        // 模拟撤销日历权限/Provider 拒绝删除：系统日历事件删不掉
        shadowOf(application).denyPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
        val (_, fragment) = openCalendarTab()
        firstItemView(fragment)

        firstItemView(fragment).findViewById<Button>(R.id.buttonDeleteEvent).performClick()
        idle()
        val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
        assertNotNull("删除前必须确认", dialog)
        dialog!!.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idle()

        awaitUntil("本地记录删除并提示手动清理") {
            repository.commitments.value.none { it.id == id } &&
                ShadowToast.getTextOfLatestToast() ==
                application.getString(R.string.toast_event_deleted_with_orphan)
        }
        assertTrue(
            "系统拒绝删除时不应真的删掉 Provider 事件",
            provider.deletedEvents.isEmpty(),
        )
    }

    private fun listCount(fragment: CalendarFragment): Int =
        fragment.requireView().findViewById<RecyclerView>(R.id.listEvents).adapter?.itemCount ?: 0

    private fun layoutList(list: RecyclerView) {
        list.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
        )
        list.layout(0, 0, 1080, 300)
        idle()
    }

    @Test
    fun `提醒定位只滚动一次 后续刷新不打断用户浏览`() {
        // 三条不同开始时间的已排期承诺，按开始时间升序展示；目标取最后一条（不在首位）
        seedScheduledCommitment("明天下午两点开会")
        seedScheduledCommitment("明天下午三点开会")
        val target = seedScheduledCommitment("明天下午四点开会")
        val (_, fragment) = openCalendarTab()
        awaitUntil("日历列表加载") { listCount(fragment) == 3 }

        val list = fragment.requireView().findViewById<RecyclerView>(R.id.listEvents)
        val targetIndex = repository.calendarEvents.value.indexOfFirst { it.commitmentId == target }
        assertTrue("目标应在列表中且不在首位（实际 index=$targetIndex）", targetIndex > 0)

        // 模拟点提醒通知进入：定位到目标条目
        fragment.locateCommitment(target)
        layoutList(list)
        val layoutManager = list.layoutManager as LinearLayoutManager
        assertTrue(
            "应滚动到目标条目区域，firstVisible=${layoutManager.findFirstVisibleItemPosition()}",
            layoutManager.findFirstVisibleItemPosition() >= 1,
        )
        assertTrue(
            "目标条目应可见，lastVisible=${layoutManager.findLastVisibleItemPosition()}，target=$targetIndex",
            layoutManager.findLastVisibleItemPosition() >= targetIndex,
        )

        // 用户自己滑回顶部后，后台列表发生变化（新写入一条安排）不应再强制滚回目标条目
        list.scrollToPosition(0)
        layoutList(list)
        assertEquals(0, layoutManager.findFirstVisibleItemPosition())
        seedScheduledCommitment("明天下午五点开会")
        awaitUntil("新安排进入列表") { listCount(fragment) == 4 }
        idle()
        layoutList(list)
        assertEquals("刷新不应再次打断用户浏览", 0, layoutManager.findFirstVisibleItemPosition())
    }

    @Test
    fun `没有日历权限时显示横幅 授予后恢复`() {
        val controller = controllers
        val (activity, fragment) = openCalendarTab()
        val banner = fragment.requireView().findViewById<View>(R.id.permissionBanner)
        assertEquals(View.VISIBLE, banner.visibility)

        grantCalendarPermissions()
        val host = controller.last()
        host.pause().resume()
        idle()

        assertEquals(View.GONE, banner.visibility)
        assertNotNull(activity)
    }
}
