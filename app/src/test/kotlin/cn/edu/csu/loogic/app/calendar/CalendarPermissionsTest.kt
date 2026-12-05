package cn.edu.csu.loogic.app.calendar

import android.Manifest
import android.app.Application
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 写日历需要读+写两个权限，缺一不可。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CalendarPermissionsTest {

    private lateinit var application: Application

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
    }

    @Test
    fun `读写权限都授予才算有权限`() {
        shadowOf(application).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )

        assertTrue(CalendarPermissions.granted(application))
    }

    @Test
    fun `只授予读权限不算有权限`() {
        shadowOf(application).grantPermissions(Manifest.permission.READ_CALENDAR)

        assertFalse(CalendarPermissions.granted(application))
    }

    @Test
    fun `只授予写权限不算有权限`() {
        shadowOf(application).grantPermissions(Manifest.permission.WRITE_CALENDAR)

        assertFalse(CalendarPermissions.granted(application))
    }
}
