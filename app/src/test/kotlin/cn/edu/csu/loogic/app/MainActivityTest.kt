package cn.edu.csu.loogic.app

import android.content.Intent
import android.os.Looper
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.app.reminder.ReminderScheduler
import cn.edu.csu.loogic.app.ui.CalendarFragment
import cn.edu.csu.loogic.ingest.IngestRuntime
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.After
import org.junit.Assert.assertEquals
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

/**
 * 主界面导航与回前台补处理：
 * - 点提醒通知应直接落到日历页（提醒只对已写入日历的承诺生效）；
 * - 回到前台应把最近原始消息补投给抽取管线（不依赖采集页是否可见）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityTest {

    private val controllers = mutableListOf<ActivityController<MainActivity>>()

    @Before
    fun setUp() {
        // 注意：不要在 @Before reset IngestRuntime——Application.onCreate 已经为当前用例创建了容器，
        // 提前 reset 会让旧容器的 purgeExpired 任务与新容器并发打开同一个 SQLite，触发锁冲突。
        CommitmentRepository.resetForTest()
    }

    @After
    fun tearDown() {
        // 销毁 Activity 以取消 lifecycleScope，避免异步补投任务串到下一个用例
        controllers.forEach { runCatching { it.destroy() } }
        controllers.clear()
        IngestRuntime.reset()
        CommitmentRepository.resetForTest()
    }

    private fun launch(intent: Intent): MainActivity {
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent).also { controllers += it }
        controller.setup()
        shadowOf(Looper.getMainLooper()).idle()
        return controller.get()
    }

    private fun awaitUntil(label: String, timeoutMillis: Long = 10_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        throw AssertionError("等待超时：$label")
    }

    @Test
    fun `没有提醒附加信息时默认采集页`() {
        val intent = Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java)

        val activity = launch(intent)
        val nav = activity.findViewById<BottomNavigationView>(R.id.bottomNav)

        assertEquals(R.id.nav_capture, nav.selectedItemId)
    }

    @Test
    fun `点提醒通知冷启动落到日历页`() {
        val intent = Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java)
            .putExtra(ReminderScheduler.EXTRA_COMMITMENT_ID, "c-reminder-1")

        val activity = launch(intent)
        val nav = activity.findViewById<BottomNavigationView>(R.id.bottomNav)

        assertEquals(R.id.nav_calendar, nav.selectedItemId)
    }

    @Test
    fun `前台收到提醒意图时切到日历页`() {
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java),
        ).also { controllers += it }.setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        val nav = activity.findViewById<BottomNavigationView>(R.id.bottomNav)
        assertEquals(R.id.nav_capture, nav.selectedItemId)

        controller.newIntent(
            Intent(activity, MainActivity::class.java)
                .putExtra(ReminderScheduler.EXTRA_COMMITMENT_ID, "c-reminder-2"),
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(R.id.nav_calendar, nav.selectedItemId)
    }

    @Test
    fun `前台收到提醒意图时切到日历页并带目标`() {
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java),
        ).also { controllers += it }.setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        val nav = activity.findViewById<BottomNavigationView>(R.id.bottomNav)
        nav.selectedItemId = R.id.nav_confirm
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "前置：应先停在待确认页",
            activity.supportFragmentManager.findFragmentById(R.id.navHost) is cn.edu.csu.loogic.app.ui.ConfirmFragment,
        )

        controller.newIntent(
            Intent(activity, MainActivity::class.java)
                .putExtra(ReminderScheduler.EXTRA_COMMITMENT_ID, "c-target-fg"),
        )
        shadowOf(Looper.getMainLooper()).idle()

        val fragment = activity.supportFragmentManager.findFragmentById(R.id.navHost)
        assertTrue("前台提醒应切到日历页，实际：$fragment", fragment is CalendarFragment)
        assertEquals(
            "c-target-fg",
            fragment?.arguments?.getString(CalendarFragment.ARG_TARGET_COMMITMENT_ID),
        )
    }

    @Test
    fun `提醒意图会把目标承诺 ID 传给日历页`() {
        val intent = Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java)
            .putExtra(ReminderScheduler.EXTRA_COMMITMENT_ID, "c-target-9")

        val activity = launch(intent)
        val fragment = activity.supportFragmentManager.findFragmentById(R.id.navHost)

        assertEquals(
            "c-target-9",
            fragment?.arguments?.getString(CalendarFragment.ARG_TARGET_COMMITMENT_ID),
        )
    }

    @Test
    fun `回到前台会把待抽取消息投给管线`() {
        val app = RuntimeEnvironment.getApplication()
        val ingest = IngestRuntime.get(app).repository
        ingest.ingestUserProvided("明天下午三点开会，记得带材料")
        // 轮询 StateFlow（内存）而不是另开数据库连接：Robolectric 的 SQLite 多连接并发会锁冲突
        awaitUntil("原始消息落库") { ingest.state.value.recent.isNotEmpty() }

        launch(Intent(app, MainActivity::class.java))

        awaitUntil("抽取结果进入承诺流") {
            CommitmentRepository.get(app).commitments.value.isNotEmpty()
        }
    }
}
