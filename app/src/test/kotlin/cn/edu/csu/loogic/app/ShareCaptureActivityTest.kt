package cn.edu.csu.loogic.app

import android.app.Application
import android.content.Intent
import android.widget.Button
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.ingest.IngestContainer
import cn.edu.csu.loogic.ingest.IngestRuntime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * 分享入口：输入校验（空/超长不保存）+ 有效文本保存并关闭 + 取消不保存。
 *
 * 保存走真实 `IngestRuntime` 采集仓库（内存外的真实 SQLite），轮询 StateFlow 验证落库。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShareCaptureActivityTest {

    private lateinit var application: Application
    private lateinit var runtime: IngestContainer

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        // 不在 @Before reset：Application.onCreate 的容器直接复用，避免与新连接抢同一 SQLite
        runtime = IngestRuntime.get(application)
        runtime.repository.clearAll()
        awaitUntil("初始状态为空") { runtime.repository.state.value.totalCount == 0 }
    }

    @After
    fun tearDown() {
        IngestRuntime.reset()
    }

    private fun launch(sharedText: String?): ShareCaptureActivity {
        val intent = Intent(application, ShareCaptureActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            sharedText?.let { putExtra(Intent.EXTRA_TEXT, it) }
        }
        return Robolectric.buildActivity(ShareCaptureActivity::class.java, intent).setup().get()
    }

    /** 按 CharSequence 写入 EXTRA_TEXT：其他应用可能放 SpannedString/HTML 等，不止 String。 */
    private fun launchWithRawExtra(extra: CharSequence?): ShareCaptureActivity {
        val intent = Intent(application, ShareCaptureActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            extra?.let { putExtra(Intent.EXTRA_TEXT, it) }
        }
        return Robolectric.buildActivity(ShareCaptureActivity::class.java, intent).setup().get()
    }

    private fun awaitUntil(label: String, timeoutMillis: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        val state = runtime.repository.state.value
        throw AssertionError("等待超时：$label；recent=${state.recent.map { it.text }}；error=${state.lastError}")
    }

    @Test
    fun `空文本点击保存不落库也不关闭页面`() {
        val activity = launch(sharedText = "   ")

        activity.findViewById<Button>(R.id.buttonSave).performClick()

        assertFalse(activity.isFinishing)
        assertFalse(ShadowToast.getTextOfLatestToast().orEmpty().contains("已保存"))
    }

    @Test
    fun `超长文本点击保存被拒并提示`() {
        val activity = launch(sharedText = "长".repeat(5001))

        activity.findViewById<Button>(R.id.buttonSave).performClick()

        assertFalse(activity.isFinishing)
        assertFalse(ShadowToast.getTextOfLatestToast().orEmpty().contains("已保存"))
    }

    @Test
    fun `有效文本保存后入采集库并关闭页面`() {
        val activity = launch(sharedText = " 明天下午三点开会，记得带材料 ")

        activity.findViewById<Button>(R.id.buttonSave).performClick()

        awaitUntil("分享内容入库") { runtime.repository.state.value.recent.any { it.text == "明天下午三点开会，记得带材料" } }
        val saved = runtime.repository.state.value.recent.first { it.text == "明天下午三点开会，记得带材料" }
        assertEquals(IngestChannel.SHARE, saved.channel)
        assertEquals(application.getString(R.string.share_source_title), saved.conversationTitle)
        assertTrue(activity.isFinishing)
        assertEquals(application.getString(R.string.toast_saved), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `CharSequence 类型的分享文本也能读入并保存`() {
        // 部分应用（如浏览器、编辑器）把 EXTRA_TEXT 放成 SpannedString，而不是 String：
        // 用 getStringExtra 会因类型转换失败拿到 null，导致分享页空白、内容静默丢失。
        val activity = launchWithRawExtra(android.text.SpannableString("明天下午三点开会，记得带材料"))
        val edit = activity.findViewById<android.widget.EditText>(R.id.editSharedText)
        assertEquals("明天下午三点开会，记得带材料", edit.text.toString())

        activity.findViewById<Button>(R.id.buttonSave).performClick()

        awaitUntil("CharSequence 分享内容入库") {
            runtime.repository.state.value.recent.any { it.text == "明天下午三点开会，记得带材料" }
        }
    }

    @Test
    fun `取消按钮直接关闭且不保存`() {
        val activity = launch(sharedText = "明天下午三点开会")

        activity.findViewById<Button>(R.id.buttonCancel).performClick()

        assertTrue(activity.isFinishing)
        Thread.sleep(100)
        assertTrue(runtime.repository.state.value.recent.isEmpty())
    }
}
