package cn.edu.csu.loogic.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * 权限被拒绝后的引导判定（纯逻辑，便于单测）。
 *
 * Android 在用户选择"不再询问"/多次拒绝后不会再弹系统授权框；此时只 toast「需要权限」会让用户
 * 找不到出路。规则：**所有必需权限都已无法再弹系统说明**（`shouldShowRequestPermissionRationale`
 * 全部为 false）时，视为需要引导去系统设置。
 */
internal object PermissionGuidance {

    fun shouldOpenSettings(
        permissions: Array<String>,
        shouldShowRationale: (String) -> Boolean,
    ): Boolean {
        if (permissions.isEmpty()) return false
        return permissions.none { shouldShowRationale(it) }
    }

    /** 打开本应用的系统详情页（权限开关所在位置），返回是否成功发起。 */
    fun openAppSettings(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            },
        )
    }.isSuccess
}
