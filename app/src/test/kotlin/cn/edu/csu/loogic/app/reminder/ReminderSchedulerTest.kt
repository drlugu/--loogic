package cn.edu.csu.loogic.app.reminder

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import cn.edu.csu.loogic.core.calendar.CalendarEventSpec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * App 内提醒的闹钟排期/取消/渠道。
 *
 * 精确闹钟不可用时必须降级成允许窗口（宁晚几分钟，不静默不提醒）；过去的提醒不排期。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReminderSchedulerTest {

    private lateinit var application: Application
    private lateinit var scheduler: ReminderScheduler
    private lateinit var alarmManager: AlarmManager

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        scheduler = ReminderScheduler(application)
        alarmManager = application.getSystemService(AlarmManager::class.java)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun tearDown() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    private fun spec(reminderInMillis: Long, id: String = "c-1"): CalendarEventSpec {
        val start = System.currentTimeMillis() + reminderInMillis + 10 * 60_000L
        return CalendarEventSpec(
            commitmentId = id,
            title = "交项目报告",
            description = "来自「应诺」的承诺",
            startMillis = start,
            endMillis = start + 60 * 60_000L,
            timeZone = "Asia/Shanghai",
            reminderMinutes = 10,
        )
    }

    private fun scheduled() = shadowOf(alarmManager).scheduledAlarms

    @Test
    fun `未来提醒按精确闹钟排期`() {
        val saved = spec(reminderInMillis = 5 * 60_000L)

        assertTrue(scheduler.schedule(saved))

        assertEquals(1, scheduled().size)
        assertEquals(AlarmManager.RTC_WAKEUP, scheduled().single().getType())
        assertTrue(
            "触发时间必须等于提醒时刻",
            kotlin.math.abs(scheduled().single().getTriggerAtMs() - saved.reminderAtMillis) < 1_000L,
        )
    }

    @Test
    fun `已经过去的提醒不排期`() {
        // start 在未来但提醒时刻（开始 - 10 分钟）已过去
        val saved = spec(reminderInMillis = -5 * 60_000L)

        assertFalse(scheduler.schedule(saved))
        assertTrue(scheduled().isEmpty())
    }

    @Test
    fun `取消会移除对应闹钟`() {
        val saved = spec(reminderInMillis = 5 * 60_000L)
        assertTrue(scheduler.schedule(saved))

        scheduler.cancel(saved.commitmentId)

        assertTrue(scheduled().isEmpty())
    }

    @Test
    fun `重复排期同一承诺只保留一个闹钟`() {
        val saved = spec(reminderInMillis = 5 * 60_000L)

        scheduler.schedule(saved)
        scheduler.schedule(saved)

        assertEquals(1, scheduled().size)
    }

    @Suppress("DEPRECATION") // Robolectric 的 ScheduledAlarm.operation 字段被标废，但仍可直接读取 PendingIntent
    @Test
    fun `排期会携带承诺解析时区供通知展示`() {
        val saved = spec(reminderInMillis = 5 * 60_000L)

        assertTrue(scheduler.schedule(saved))

        val operation = scheduled().single().operation
        assertNotNull(operation)
        assertEquals(
            "Asia/Shanghai",
            shadowOf(operation).savedIntent.getStringExtra(ReminderScheduler.EXTRA_TIME_ZONE),
        )
        assertEquals(saved.endMillis, shadowOf(operation).savedIntent.getLongExtra(ReminderScheduler.EXTRA_END, 0L))
    }

    @Test
    fun `不能排精确闹钟时降级为允许窗口`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val saved = spec(reminderInMillis = 5 * 60_000L)

        assertTrue(scheduler.schedule(saved))

        val alarm = scheduled().single()
        assertEquals(10 * 60_000L, alarm.windowLengthMs)
    }

    @Test
    fun `提醒渠道只创建一次且为高优先级`() {
        val notificationManager = application.getSystemService(NotificationManager::class.java)

        ReminderScheduler.ensureChannel(application)
        ReminderScheduler.ensureChannel(application)

        val channel = notificationManager.getNotificationChannel(ReminderScheduler.CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertEquals(1, shadowOf(notificationManager).notificationChannels.count { it.id == ReminderScheduler.CHANNEL_ID })
    }
}
