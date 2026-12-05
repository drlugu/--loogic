package cn.edu.csu.loogic.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 权限被永久拒绝后的引导判定。 */
class PermissionGuidanceTest {

    private val calendar = arrayOf("android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR")

    @Test
    fun `所有必需权限都不再弹框时引导去设置`() {
        assertTrue(
            PermissionGuidance.shouldOpenSettings(calendar) { false },
        )
    }

    @Test
    fun `还有权限可以弹说明框时只提示不引导设置`() {
        assertFalse(
            PermissionGuidance.shouldOpenSettings(calendar) { permission ->
                permission == "android.permission.WRITE_CALENDAR"
            },
        )
    }

    @Test
    fun `空权限列表不引导`() {
        assertFalse(PermissionGuidance.shouldOpenSettings(emptyArray()) { true })
    }
}
