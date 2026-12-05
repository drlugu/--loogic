package cn.edu.csu.loogic.app.ui

import androidx.appcompat.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import android.widget.Button
import cn.edu.csu.loogic.app.MainActivity
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.app.data.AppPreferences
import cn.edu.csu.loogic.app.data.CommitmentRepository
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
 * 采集页关键流程的 View 层测试：演示数据、隐私开关、导出确认与清空、粘贴保存。
 *
 * 不引入 fragment-testing 依赖：直接以 MainActivity（清单里注册过）为宿主切到采集页，
 * 再操作真实 Fragment 的按钮与对话框。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CaptureFragmentTest {

    private val controllers = mutableListOf<ActivityController<MainActivity>>()
    private lateinit var application: android.app.Application
    private lateinit var runtime: cn.edu.csu.loogic.ingest.IngestContainer

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        CommitmentRepository.resetForTest()
        runtime = IngestRuntime.get(application)
        runtime.repository.clearAll()
        awaitUntil("初始状态为空") { runtime.repository.state.value.totalCount == 0 }
        AppPreferences(application).setHideMessageText(false)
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

    private fun launchCaptureFragment(): CaptureFragment {
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(application, MainActivity::class.java),
        ).also { controllers += it }
        controller.setup()
        idle()
        val fragment = controller.get().supportFragmentManager.findFragmentById(R.id.navHost)
        assertTrue("默认应停在采集页，实际：$fragment", fragment is CaptureFragment)
        return fragment as CaptureFragment
    }

    private fun CaptureFragment.button(id: Int): Button = requireView().findViewById(id)

    private fun clickPositive(dialog: AlertDialog) {
        val button = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        assertNotNull("对话框缺少确认按钮", button)
        button.performClick()
        idle()
    }

    @Test
    fun `演示按钮加载三条样例`() {
        val fragment = launchCaptureFragment()

        fragment.button(R.id.buttonDemo).performClick()

        awaitUntil("三条演示消息入库") { runtime.repository.state.value.totalCount == 3 }
        assertEquals(3, runtime.repository.state.value.recent.size)
    }

    @Test
    fun `隐私开关切换并写入偏好`() {
        val fragment = launchCaptureFragment()
        val preferences = AppPreferences(application)
        assertFalse(preferences.hideMessageText())

        fragment.button(R.id.buttonPrivacy).performClick()
        idle()

        assertTrue(preferences.hideMessageText())
        assertEquals(
            application.getString(R.string.action_privacy_on),
            fragment.button(R.id.buttonPrivacy).text.toString(),
        )
    }

    @Test
    fun `导出前先弹确认且报告不含聊天原文`() {
        val fragment = launchCaptureFragment()
        fragment.button(R.id.buttonDemo).performClick()
        awaitUntil("演示消息入库") { runtime.repository.state.value.totalCount == 3 }

        fragment.button(R.id.buttonExport).performClick()
        idle()
        val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
        assertNotNull("导出前必须有内容范围确认框", dialog)

        clickPositive(dialog!!)

        val chooser = shadowOf(controllers.last().get()).nextStartedActivity
        assertNotNull("确认后应经系统分享发出报告", chooser)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = androidx.core.content.IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)
        assertNotNull(send)
        val report = send?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue("报告应说明已隐去原文", report.contains("已隐去原文"))
        assertFalse("报告不能含聊天原文", report.contains("明天下午三点开会"))
    }

    @Test
    fun `清空需确认并清空原文`() {
        val fragment = launchCaptureFragment()
        fragment.button(R.id.buttonDemo).performClick()
        awaitUntil("演示消息入库") { runtime.repository.state.value.totalCount == 3 }

        fragment.button(R.id.buttonClear).performClick()
        idle()
        val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
        assertNotNull("清空前必须有确认框", dialog)

        clickPositive(dialog!!)

        awaitUntil("原文清空") { runtime.repository.state.value.totalCount == 0 }
        assertTrue(runtime.repository.state.value.recent.isEmpty())
        // 清空是异步任务：提示必须等真正清空后才出现（T-89）
        awaitUntil("清空完成后才提示") {
            org.robolectric.shadows.ShadowToast.getTextOfLatestToast() ==
                application.getString(R.string.toast_cleared)
        }
    }

    @Test
    fun `粘贴内容保存到采集库`() {
        val fragment = launchCaptureFragment()
        val clipboard = application.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("paste", "后天上午十点交实验报告"))

        fragment.button(R.id.buttonPaste).performClick()
        idle()
        val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
        assertNotNull("粘贴按钮应弹出输入框", dialog)

        clickPositive(dialog!!)

        awaitUntil("粘贴内容入库") {
            runtime.repository.state.value.recent.any { it.text == "后天上午十点交实验报告" }
        }
    }
}
