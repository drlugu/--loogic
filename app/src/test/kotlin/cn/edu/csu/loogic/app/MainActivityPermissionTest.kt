package cn.edu.csu.loogic.app

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Looper
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.ingest.IngestRuntime
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/**
 * 主界面启动时的通知权限请求（Android 13+）：
 * - 未授予 → 启动即请求 POST_NOTIFICATIONS；
 * - 已授予 → 不再重复打扰。
 *
 * 这是提醒能否显示的前置条件（P1/P4 相关），此前只有人工观察。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityPermissionTest {

    private val controllers = mutableListOf<ActivityController<MainActivity>>()
    private lateinit var application: Application

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        CommitmentRepository.resetForTest()
        // 注意：不要在 @Before reset IngestRuntime（Application.onCreate 已创建容器，
        // 立刻重建会与新容器的 purge 任务抢同一 SQLite）。
    }

    @After
    fun tearDown() {
        controllers.forEach { runCatching { it.destroy() } }
        controllers.clear()
        IngestRuntime.reset()
        CommitmentRepository.resetForTest()
    }

    private fun launch(): MainActivity {
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(application, MainActivity::class.java),
        ).also { controllers += it }
        controller.setup()
        shadowOf(Looper.getMainLooper()).idle()
        return controller.get()
    }

    @Test
    fun `未授予通知权限时启动会发起请求`() {
        val activity = launch()

        val request = shadowOf(activity).lastRequestedPermission

        assertNotNull("Android 13+ 未授权时应请求 POST_NOTIFICATIONS", request)
        assertArrayEquals(arrayOf(Manifest.permission.POST_NOTIFICATIONS), request!!.requestedPermissions)
    }

    @Test
    fun `已授予通知权限时启动不再请求`() {
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        val activity = launch()

        assertNull("已授权时不应再次弹权限请求", shadowOf(activity).lastRequestedPermission)
    }
}
