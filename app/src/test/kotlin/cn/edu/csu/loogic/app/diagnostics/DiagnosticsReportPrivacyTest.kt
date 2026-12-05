package cn.edu.csu.loogic.app.diagnostics

import android.content.Context
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage
import cn.edu.csu.loogic.ingest.data.IngestSettings
import cn.edu.csu.loogic.ingest.data.IngestState
import cn.edu.csu.loogic.ingest.diagnostics.DiagnosticsReport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 自检报告会经系统分享交给其他应用，必须满足「原文不出设备」的隐私约束：
 * 不含聊天原文、发送者与会话名，只保留可诊断的元数据。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiagnosticsReportPrivacyTest {

    private lateinit var context: Context
    private lateinit var settings: IngestSettings

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        settings = IngestSettings(context)
    }

    private fun message(
        text: String,
        sender: String,
        conversationTitle: String,
    ) = RawMessage(
        id = "m-1",
        sourcePackage = "com.tencent.mm",
        conversationKey = "conv-1",
        conversationTitle = conversationTitle,
        sender = sender,
        text = text,
        receivedAtMillis = 1_700_000_000_000L,
        capturedAtMillis = 1_700_000_000_000L,
        channel = IngestChannel.NOTIFICATION,
        confidence = 0.9f,
        contentComplete = true,
    )

    @Test
    fun `分享报告不包含聊天原文发送者与会话名`() {
        val state = IngestState(
            recent = listOf(message("绝密聊天内容ABC", "张三", "项目群")),
            todayCount = 1,
            totalCount = 2,
            lastEventAtMillis = 1_700_000_000_000L,
        )

        val report = DiagnosticsReport.build(context, state, settings)

        assertFalse("报告不得包含聊天原文", report.contains("绝密聊天内容ABC"))
        assertFalse("报告不得包含发送者", report.contains("张三"))
        assertFalse("报告不得包含会话名", report.contains("项目群"))
        assertTrue(report.contains("采集自检报告"))
        assertTrue("应保留今日入库统计", report.contains("今日入库：1 条"))
    }

    @Test
    fun `分享报告保留可诊断元数据`() {
        val state = IngestState(recent = listOf(message("abc", "李四", "会话")))

        val report = DiagnosticsReport.build(context, state, settings)

        assertTrue("应保留来源应用标签", report.contains("微信"))
        assertTrue("应保留通道", report.contains("通知监听"))
        assertTrue("应保留正文长度元数据", report.contains("正文 3 字"))
        assertTrue("应保留可信度", report.contains("可信度 90%"))
        assertTrue("应明确标注已隐去原文", report.contains("已隐去原文"))
    }
}
