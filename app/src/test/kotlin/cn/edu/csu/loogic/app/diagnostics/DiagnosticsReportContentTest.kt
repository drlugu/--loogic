package cn.edu.csu.loogic.app.diagnostics

import android.content.Context
import cn.edu.csu.loogic.core.ingest.RejectReason
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage
import cn.edu.csu.loogic.ingest.data.IngestSettings
import cn.edu.csu.loogic.ingest.data.IngestState
import cn.edu.csu.loogic.ingest.diagnostics.DiagnosticsReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 自检报告的内容完整性：空状态排查建议、丢弃原因提示、条数上限、允许列表为空时的展示。
 *
 * 隐私约束见 `DiagnosticsReportPrivacyTest`；这里验证「可诊断信息」本身没有丢。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiagnosticsReportContentTest {

    private lateinit var context: Context
    private lateinit var settings: IngestSettings

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        settings = IngestSettings(context)
    }

    private fun message(id: String, text: String = "明天下午三点开会") = RawMessage(
        id = id,
        sourcePackage = "com.tencent.mm",
        conversationKey = "conv-1",
        conversationTitle = "三人小组",
        sender = "张三",
        text = text,
        receivedAtMillis = 1_700_000_000_000L,
        capturedAtMillis = 1_700_000_000_000L,
        channel = IngestChannel.NOTIFICATION,
        confidence = 0.9f,
        contentComplete = true,
    )

    @Test
    fun `空状态报告给出排查顺序`() {
        val report = DiagnosticsReport.build(context, IngestState(), settings, nowMillis = 1_700_000_000_000L)

        assertTrue(report.contains("通知使用权"))
        assertTrue("空列表应给出排查顺序", report.contains("1) 通知使用权是否开启"))
        assertTrue(report.contains("通知使用权是否开启；2) 目标应用是否在允许列表"))
    }

    @Test
    fun `丢弃原因与针对性提示都写进报告`() {
        val state = IngestState(
            rejectCounts = mapOf(
                RejectReason.PLACEHOLDER to 2,
                RejectReason.PACKAGE_NOT_ALLOWED to 1,
                RejectReason.CAPTURE_DISABLED to 0,
            ),
        )

        val report = DiagnosticsReport.build(context, state, settings, nowMillis = 1_700_000_000_000L)

        assertTrue(report.contains("${RejectReason.PLACEHOLDER.label}：2 条"))
        assertTrue(report.contains("${RejectReason.PACKAGE_NOT_ALLOWED.label}：1 条"))
        assertTrue("0 条的原因不应出现在报告里", !report.contains("${RejectReason.CAPTURE_DISABLED.label}：0 条"))
        assertTrue("占位内容应给出通知详情提示", report.contains("关闭了通知详情"))
        assertTrue("非允许应用应给出勾选提示", report.contains("应用不在允许列表"))
    }

    @Test
    fun `最近消息最多展示十条并提示截断`() {
        val recent = (1..12).map { message(id = "m-$it") }
        val report = DiagnosticsReport.build(
            context,
            IngestState(recent = recent, todayCount = 12, totalCount = 12),
            settings,
            nowMillis = 1_700_000_000_000L,
        )

        val shown = Regex("正文 \\d+ 字").findAll(report).count()
        assertEquals(10, shown)
        assertTrue(report.contains("（仅显示最近 10 条）"))
    }

    @Test
    fun `正文长度按用户感知字符统计`() {
        // emoji 代理对在 UTF-16 里 length=2，但用户看到 1 个字；报告里的字数应与界面同口径（T-87）
        val report = DiagnosticsReport.build(
            context,
            IngestState(recent = listOf(message(id = "m-emoji", text = "😀😀")), todayCount = 1, totalCount = 1),
            settings,
            nowMillis = 1_700_000_000_000L,
        )

        assertTrue("应显示 2 字，实际报告：$report", report.contains("正文 2 字"))
        assertTrue("不应显示 UTF-16 的 4 字", !report.contains("正文 4 字"))
    }

    @Test
    fun `允许列表为空时明确显示无`() {
        settings.setAllowedPackages(emptySet())

        val report = DiagnosticsReport.build(context, IngestState(), settings, nowMillis = 1_700_000_000_000L)

        assertTrue(report.contains("允许应用：无"))
        assertTrue("保留天数也应写进报告", report.contains("原文保留：7 天"))
    }
}
