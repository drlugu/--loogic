package cn.edu.csu.loogic.app

import android.content.Intent
import android.os.Looper
import androidx.fragment.app.Fragment
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.app.ui.CalendarFragment
import cn.edu.csu.loogic.app.ui.CaptureFragment
import cn.edu.csu.loogic.app.ui.ConfirmFragment
import cn.edu.csu.loogic.ingest.IngestRuntime
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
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

/** 三页签的切换与 Activity 重建（旋转/进程恢复）后的页签保持。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityStateTest {

    private val controllers = mutableListOf<ActivityController<MainActivity>>()

    @Before
    fun setUp() {
        CommitmentRepository.resetForTest()
    }

    @After
    fun tearDown() {
        controllers.forEach { runCatching { it.destroy() } }
        controllers.clear()
        IngestRuntime.reset()
        CommitmentRepository.resetForTest()
    }

    private fun launch(): ActivityController<MainActivity> {
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java),
        ).also { controllers += it }
        controller.setup()
        idle()
        return controller
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun MainActivity.nav(): BottomNavigationView = findViewById(R.id.bottomNav)

    private fun MainActivity.currentFragment(): Fragment? =
        supportFragmentManager.findFragmentById(R.id.navHost)

    @Test
    fun `页签切换创建对应页面`() {
        val activity = launch().get()
        assertTrue(activity.currentFragment() is CaptureFragment)

        activity.nav().selectedItemId = R.id.nav_confirm
        idle()
        assertTrue(activity.currentFragment() is ConfirmFragment)

        activity.nav().selectedItemId = R.id.nav_calendar
        idle()
        assertTrue(activity.currentFragment() is CalendarFragment)
    }

    @Test
    fun `重复点当前页签不重建页面`() {
        val activity = launch().get()
        val capture = activity.currentFragment()

        activity.nav().selectedItemId = R.id.nav_capture
        idle()

        assertSame(capture, activity.currentFragment())
    }

    @Test
    fun `Activity 重建后保持当前页签`() {
        val controller = launch()
        val activity = controller.get()
        activity.nav().selectedItemId = R.id.nav_calendar
        idle()
        assertTrue(activity.currentFragment() is CalendarFragment)

        controller.recreate()
        idle()

        val recreated = controller.get()
        assertNotNull(recreated.currentFragment())
        assertEquals(R.id.nav_calendar, recreated.nav().selectedItemId)
        assertTrue(
            "重建后应仍停在日历页，实际：${recreated.currentFragment()}",
            recreated.currentFragment() is CalendarFragment,
        )
    }
}
