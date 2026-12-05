package cn.edu.csu.loogic.app.platform

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import cn.edu.csu.loogic.ingest.platform.CaptureAccessibilityService
import cn.edu.csu.loogic.ingest.platform.CaptureNotificationListenerService
import cn.edu.csu.loogic.ingest.platform.PermissionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import android.content.Intent

/**
 * 三处授权状态的读取与设置页跳转。
 *
 * 刻意只读系统状态（不缓存、不猜）：「没授权」和「没消息」必须在自检页可区分，
 * 所以这里按 Settings.Secure 的真实写入口径做断言。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PermissionStateTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private fun accessibilityComponent(): ComponentName =
        ComponentName(context, CaptureAccessibilityService::class.java)

    private fun setAccessibility(
        masterSwitch: Int,
        services: String?,
    ) {
        Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, masterSwitch)
        if (services == null) {
            Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, null)
        } else {
            Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services)
        }
    }

    @Test
    fun `无障碍总开关关闭时视为未授权`() {
        setAccessibility(masterSwitch = 0, services = accessibilityComponent().flattenToString())

        assertFalse(PermissionState.isAccessibilityEnabled(context))
    }

    @Test
    fun `无障碍服务在列表里时视为已授权`() {
        setAccessibility(masterSwitch = 1, services = accessibilityComponent().flattenToString())

        assertTrue(PermissionState.isAccessibilityEnabled(context))
    }

    @Test
    fun `无障碍服务短格式同样能识别`() {
        setAccessibility(masterSwitch = 1, services = accessibilityComponent().flattenToShortString())

        assertTrue(PermissionState.isAccessibilityEnabled(context))
    }

    @Test
    fun `无障碍列表里没有本应用时视为未授权`() {
        val other = ComponentName(context, "cn.edu.csu.loogic.other.Service")
        setAccessibility(masterSwitch = 1, services = other.flattenToString())

        assertFalse(PermissionState.isAccessibilityEnabled(context))
    }

    @Test
    fun `通知使用权按已启用监听包判断`() {
        val listener = ComponentName(context, CaptureNotificationListenerService::class.java).flattenToString()
        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", listener)
        assertTrue(PermissionState.isNotificationListenerEnabled(context))

        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", "")
        assertFalse(PermissionState.isNotificationListenerEnabled(context))
    }

    @Test
    fun `设置页跳转动作与应用包名正确`() {
        val listenerSettings = PermissionState.notificationListenerSettings(context)
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, listenerSettings.action)
        assertTrue(listenerSettings.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)

        val accessibility = PermissionState.accessibilitySettings(context)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, accessibility.action)
        assertTrue(accessibility.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)

        val appSettings = PermissionState.appNotificationSettings(context)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, appSettings.action)
        assertEquals(context.packageName, appSettings.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertTrue(appSettings.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
