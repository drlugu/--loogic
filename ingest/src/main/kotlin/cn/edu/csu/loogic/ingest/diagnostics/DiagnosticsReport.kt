package cn.edu.csu.loogic.ingest.diagnostics

import android.content.Context
import android.os.Build
import cn.edu.csu.loogic.core.ingest.RejectReason
import cn.edu.csu.loogic.core.text.TextLength
import cn.edu.csu.loogic.ingest.data.IngestSettings
import cn.edu.csu.loogic.ingest.data.IngestState
import cn.edu.csu.loogic.ingest.data.KnownChatApps
import cn.edu.csu.loogic.ingest.platform.PermissionState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 生成一份可复制、可粘贴给人看的自检报告。
 *
 * 用途有三个，都很实际：
 * 1. 真机验证当天，直接把报告贴进 `docs/m1-消息接入.md` 的实测记录，不用手抄；
 * 2. 给老师看"我们现在做到哪一步"，比口头描述可信；
 * 3. 出问题时（采不到数据）第一时间能判断是权限、白名单还是系统裁剪。
 *
 * **隐私约束（T-18 复核）**：报告会被系统分享给其他应用，因此**不得包含聊天原文、
 * 发送者与会话名称**；只保留来源应用、通道、时间、正文长度、完整度与可信度等元数据。
 * 需要看原文时在应用内采集页查看，原文不出本机。
 */
object DiagnosticsReport {

    private val timeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

    fun build(
        context: Context,
        state: IngestState,
        settings: IngestSettings,
        nowMillis: Long = System.currentTimeMillis(),
    ): String = buildString {
        appendLine("应诺 · 采集自检报告")
        appendLine("生成时间：${timeFormatter.format(Instant.ofEpochMilli(nowMillis))}")
        appendLine("应用：${context.packageName} ${versionName(context)}")
        appendLine("设备：${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine()

        appendLine("【一、授权与开关】")
        appendLine("通知使用权：${yesNo(PermissionState.isNotificationListenerEnabled(context))}")
        appendLine("无障碍授权：${yesNo(PermissionState.isAccessibilityEnabled(context))}")
        appendLine("无障碍通道开关：${yesNo(settings.isAccessibilityChannelEnabled())}")
        appendLine("采集总开关：${yesNo(settings.isCaptureEnabled())}")
        appendLine("原文保留：${settings.retentionDays()} 天")
        appendLine("允许应用：${describeAllowed(settings.allowedPackages())}")
        appendLine()

        appendLine("【二、采集结果】")
        appendLine("今日入库：${state.todayCount} 条")
        appendLine("库中合计：${state.totalCount} 条")
        appendLine("最近事件：${state.lastEventAtMillis?.let { timeFormatter.format(Instant.ofEpochMilli(it)) } ?: "无"}")
        state.lastError?.let { appendLine("最近异常：$it") }
        appendLine()

        appendLine("【三、被丢弃的（本次进程累计）】")
        if (state.rejectCounts.isEmpty()) {
            appendLine("无")
        } else {
            RejectReason.entries.forEach { reason ->
                val count = state.rejectCounts[reason] ?: 0
                if (count > 0) appendLine("${reason.label}：$count 条")
            }
            if (state.rejectCounts.getOrDefault(RejectReason.PLACEHOLDER, 0) > 0) {
                appendLine("提示：出现大量「仅占位内容」说明目标应用关闭了通知详情，主通道拿不到正文。")
            }
            if (state.rejectCounts.getOrDefault(RejectReason.PACKAGE_NOT_ALLOWED, 0) > 0) {
                appendLine("提示：有应用不在允许列表，去设置页勾选后才会计入。")
            }
        }
        appendLine()

        appendLine("【四、最近 ${state.recent.size} 条消息】（已隐去原文/发送者/会话名，只保留元数据）")
        if (state.recent.isEmpty()) {
            appendLine("暂无。若手机上有新消息却一直为空，按此顺序排查：")
            appendLine("1) 通知使用权是否开启；2) 目标应用是否在允许列表；")
            appendLine("3) 该应用是否关闭了“通知显示消息详情”；4) 是否被系统电池优化杀掉。")
        } else {
            state.recent.take(PREVIEW_LIMIT).forEach { message ->
                appendLine(
                    "[${timeFormatter.format(Instant.ofEpochMilli(message.receivedAtMillis))}] " +
                        "${KnownChatApps.labelOf(message.sourcePackage)} · ${message.channel.label} · " +
                        "正文 ${TextLength.codePoints(message.text)} 字 · " +
                        "${if (message.contentComplete) "完整" else "截断"} · " +
                        "可信度 ${(message.confidence * 100).toInt()}%",
                )
            }
            if (state.recent.size > PREVIEW_LIMIT) {
                appendLine("……（仅显示最近 $PREVIEW_LIMIT 条）")
            }
        }
    }

    private fun describeAllowed(packages: Set<String>): String =
        if (packages.isEmpty()) {
            "无"
        } else {
            packages.sorted().joinToString("、") { "${KnownChatApps.labelOf(it)}($it)" }
        }

    private fun yesNo(value: Boolean): String = if (value) "已开启" else "未开启"

    private fun versionName(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }.getOrDefault("unknown")

    private const val PREVIEW_LIMIT = 10
}
