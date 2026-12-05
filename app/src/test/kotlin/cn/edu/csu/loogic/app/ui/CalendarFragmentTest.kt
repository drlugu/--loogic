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
import androidx.recyclerview.widget.RecyclerView
import cn.edu.csu.loogic.app.MainActivity
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.app.calendar.FakeCalendarProvider
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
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
    private fun seedScheduledCommitment(): String {
        grantCalendarPermissions()
        repository.process(listOf(rawMessage("明天下午三点开会")))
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
