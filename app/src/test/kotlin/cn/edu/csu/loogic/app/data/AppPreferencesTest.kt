package cn.edu.csu.loogic.app.data

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 应用设置：提醒分钟数边界、时区覆盖、原文遮挡开关。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppPreferencesTest {

    private lateinit var preferences: AppPreferences

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        preferences = AppPreferences(context)
    }

    @Test
    fun `提醒分钟数默认 10 且被限制在 0 到 120`() {
        assertEquals(10, preferences.reminderMinutes())

        preferences.setReminderMinutes(999)
        assertEquals(120, preferences.reminderMinutes())

        preferences.setReminderMinutes(-5)
        assertEquals(0, preferences.reminderMinutes())
    }

    @Test
    fun `时区覆盖可设置且空值表示跟随系统`() {
        assertNull(preferences.userTimeZone())

        preferences.setUserTimeZone("Asia/Tokyo")
        assertEquals("Asia/Tokyo", preferences.userTimeZone())

        preferences.setUserTimeZone("   ")
        assertNull(preferences.userTimeZone())

        preferences.setUserTimeZone(null)
        assertNull(preferences.userTimeZone())
    }

    @Test
    fun `原文遮挡默认关闭且可持久切换`() {
        assertFalse(preferences.hideMessageText())

        preferences.setHideMessageText(true)
        assertTrue(AppPreferences(RuntimeEnvironment.getApplication()).hideMessageText())

        preferences.setHideMessageText(false)
        assertFalse(preferences.hideMessageText())
    }

    @Test
    fun `通知权限请求标记默认关闭且可持久记录`() {
        assertFalse(preferences.notificationPermissionRequested())

        preferences.markNotificationPermissionRequested()

        assertTrue(preferences.notificationPermissionRequested())
        assertTrue(
            "新实例应读到同一标记（持久化）",
            AppPreferences(RuntimeEnvironment.getApplication()).notificationPermissionRequested(),
        )
    }
}
