package cn.edu.csu.loogic.app

import android.app.AlarmManager
import android.app.Application
import android.content.Intent
import android.os.Looper
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.app.data.CommitmentStore
import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentDirection
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.Evidence
import cn.edu.csu.loogic.core.commitment.Owner
import cn.edu.csu.loogic.core.commitment.TimeExpr
import cn.edu.csu.loogic.core.commitment.TimePrecision
import cn.edu.csu.loogic.ingest.IngestRuntime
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
 * 冷启动补恢复提醒（T-78）。
 *
 * 背景：`BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` 能兜住重启与应用更新，但应用被 force-stop 后
 * 系统会清空 AlarmManager 闹钟，用户重新打开应用时没有任何广播——[MainActivity] 进入时必须
 * 按本地库补排一次。真机的 force-stop 行为无法在 JVM 复现，这里验证
 * 「启动主界面 → 仓储层补恢复 → 闹钟已排」这条链路。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReminderColdStartTest {

    private lateinit var application: Application
    private lateinit var store: CommitmentStore
    private val controllers = mutableListOf<ActivityController<MainActivity>>()

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        CommitmentRepository.resetForTest()
        store = CommitmentStore(application)
        store.clearAll()
    }

    @After
    fun tearDown() {
        controllers.forEach { runCatching { it.destroy() } }
        controllers.clear()
        store.clearAll()
        store.close()
        CommitmentRepository.resetForTest()
        IngestRuntime.reset()
    }

    @Test
    fun `进入主界面会补恢复已排期承诺的提醒`() {
        val start = System.currentTimeMillis() + 2 * 60 * 60 * 1000L
        store.save(
            Commitment(
                id = "cold-start-reminder",
                direction = CommitmentDirection.ME,
                owner = Owner.Self,
                what = "冷启动补恢复",
                time = TimeExpr.window(
                    "两小时后开会",
                    System.currentTimeMillis(),
                    start,
                    start + 3_600_000L,
                    TimePrecision.HOUR,
                    "Asia/Shanghai",
                ),
                evidence = Evidence(
                    messageId = "m-cold-start",
                    quote = "两小时后开会",
                    messageReceivedAtMillis = System.currentTimeMillis(),
                    conversationKey = "conv-1",
                ),
                confidence = 0.9f,
                needsConfirm = false,
                status = CommitmentStatus.SCHEDULED,
                extractedAtMillis = System.currentTimeMillis(),
            ),
        )
        val alarms = shadowOf(application.getSystemService(AlarmManager::class.java))
        assertTrue("用例开始前不应有闹钟", alarms.scheduledAlarms.isEmpty())

        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(application, MainActivity::class.java),
        ).also { controllers += it }
        controller.setup()
        shadowOf(Looper.getMainLooper()).idle()

        awaitUntil("主界面启动后补恢复提醒") { alarms.scheduledAlarms.size == 1 }
        assertEquals(start - 10 * 60_000L, alarms.scheduledAlarms.single().triggerAtMs)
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
}
