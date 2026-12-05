package cn.edu.csu.loogic.app.ui

import android.Manifest
import android.app.Application
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.Button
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
 * 待确认页的「时间冲突」分支：与已排期承诺重叠时先询问，用户可强制写入或取消。
 *
 * 用 [FakeCalendarProvider] 让「确认写日历」在 JVM 内可走通。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConfirmFragmentConflictTest {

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
        val dialog = ShadowDialog.getLatestDialog()
        throw AssertionError("等待超时：$label；dialog=$dialog；commitments=${repository.commitments.value.map { it.id to it.status }}")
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

    private fun seedPending(text: String): String {
        val before = repository.commitments.value.map { it.id }.toSet()
        repository.process(listOf(rawMessage(text)))
        awaitUntil("生成待确认承诺：$text") {
            repository.commitments.value.any { it.id !in before && it.status == CommitmentStatus.PENDING_CONFIRM }
        }
        return repository.commitments.value.first { it.id !in before }.id
    }

    private fun seedScheduled(text: String): String {
        shadowOf(application).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val id = seedPending(text)
        repository.confirm(id)
        awaitUntil("承诺已排期：$text") { repository.commitments.value.first { it.id == id }.status == CommitmentStatus.SCHEDULED }
        return id
    }

    private fun commitment(id: String) = repository.commitments.value.firstOrNull { it.id == id }

    private fun openConfirmTab(): ConfirmFragment {
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(application, MainActivity::class.java),
        ).also { controllers += it }
        controller.setup()
        idle()
        val activity = controller.get()
        activity.findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_confirm
        idle()
        val fragment = activity.supportFragmentManager.findFragmentById(R.id.navHost)
        assertTrue("应切到待确认页，实际：$fragment", fragment is ConfirmFragment)
        return fragment as ConfirmFragment
    }

    private fun firstConfirmButton(fragment: ConfirmFragment): Button {
        val list = fragment.requireView().findViewById<RecyclerView>(R.id.listCommitments)
        list.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST),
        )
        list.layout(0, 0, 1080, 1920)
        idle()
        val holder = list.findViewHolderForAdapterPosition(0)
        assertNotNull("待确认列表应有第一条", holder)
        return holder!!.itemView.findViewById(R.id.buttonConfirm)
    }

    private fun latestDialog(): AlertDialog? = ShadowDialog.getLatestDialog() as? AlertDialog

    @Test
    fun `时间冲突时弹窗询问 强制写入成功`() {
        seedScheduled("明天下午三点开会")
        val conflicting = seedPending("明天下午三点开会讨论")
        awaitUntil("冲突候选时间已解析") { commitment(conflicting)?.time?.hasResolvedWindow == true }
        val fragment = openConfirmTab()

        firstConfirmButton(fragment).performClick()
        awaitUntil("冲突确认弹窗出现") { latestDialog() != null }

        val dialog = latestDialog()
        assertNotNull("与已排期承诺重叠时应弹出冲突确认", dialog)
        dialog!!.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idle()

        awaitUntil("强制写入后已排期") { commitment(conflicting)?.status == CommitmentStatus.SCHEDULED }
        assertTrue(repository.calendarEvents.value.any { it.commitmentId == conflicting })
    }

    @Test
    fun `冲突弹窗取消则保持待确认`() {
        seedScheduled("明天下午三点开会")
        val conflicting = seedPending("明天下午三点开会讨论")
        awaitUntil("冲突候选时间已解析") { commitment(conflicting)?.time?.hasResolvedWindow == true }
        val fragment = openConfirmTab()

        firstConfirmButton(fragment).performClick()
        awaitUntil("冲突确认弹窗出现") { latestDialog() != null }
        val dialog = latestDialog()
        assertNotNull("应弹出冲突确认", dialog)
        dialog!!.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
        idle()

        assertEquals(CommitmentStatus.PENDING_CONFIRM, commitment(conflicting)?.status)
        assertTrue(repository.calendarEvents.value.none { it.commitmentId == conflicting })
    }
}
