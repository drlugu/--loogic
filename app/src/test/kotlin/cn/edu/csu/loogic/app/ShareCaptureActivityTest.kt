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
    fun `取消按钮直接关闭且不保存`() {
        val activity = launch(sharedText = "明天下午三点开会")

        activity.findViewById<Button>(R.id.buttonCancel).performClick()

        assertTrue(activity.isFinishing)
        Thread.sleep(100)
        assertTrue(runtime.repository.state.value.recent.isEmpty())
    }
}
