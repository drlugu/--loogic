package cn.edu.csu.loogic.app

import android.Manifest
import android.app.Application
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import cn.edu.csu.loogic.app.data.AppPreferences
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.ingest.IngestRuntime
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertTrue(
            "请求过之后应记录标记，避免下次启动重复请求",
            AppPreferences(application).notificationPermissionRequested(),
        )
    }

    @Test
    fun `已授予通知权限时启动不再请求`() {
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        val activity = launch()

        assertNull("已授权时不应再次弹权限请求", shadowOf(activity).lastRequestedPermission)
    }

    @Test
    fun `请求过且被永久拒绝时弹设置引导并能打开系统设置`() {
        // 之前已请求过，且系统不再弹授权框（Robolectric 默认 rationale=false）
        AppPreferences(application).markNotificationPermissionRequested()

        val activity = launch()

        val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
        assertNotNull("永久拒绝后应弹出通知权限设置引导", dialog)
        assertTrue(dialog!!.isShowing)
        assertEquals(
            "设置引导对话框应带「去设置」按钮",
            application.getString(R.string.confirm_permission_settings_open),
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.text?.toString(),
        )

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            shadowOf(activity).nextStartedActivity?.action,
        )
    }

    @Test
    fun `请求过但仍可再次弹框时重新请求而不是引导设置`() {
        AppPreferences(application).markNotificationPermissionRequested()
        shadowOf(application.packageManager).setShouldShowRequestPermissionRationale(
            Manifest.permission.POST_NOTIFICATIONS,
            true,
        )

        val activity = launch()

        val request = shadowOf(activity).lastRequestedPermission
        assertNotNull("仍可弹框时应再次请求权限", request)
        assertNull("仍可弹框时不应弹设置引导", ShadowDialog.getLatestDialog())
    }
}
