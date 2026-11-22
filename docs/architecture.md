# 架构与数据流

## 一、三层与三条线

```
┌──────────────────────────────────────────────┐
│  app        界面 / 分享入口 / 粘贴入口         │  只有 UI 与装配
├──────────────────────────────────────────────┤
│  ingest     Android 适配层                     │  系统对象 → 纯数据
│             通知监听、无障碍、SQLite、设置      │
├──────────────────────────────────────────────┤
│  core       纯 Kotlin                          │  所有判断在这里
│             契约、管线、去重、可信度            │
└──────────────────────────────────────────────┘
```

依赖只能向下。`core` 模块的 `build.gradle.kts` 里没有 `com.android.library`，这是硬约束，靠构建脚本保证，不靠自觉。

## 二、一条消息的旅程

```
系统通知
   │  NotificationPayloadFactory（ingest/platform）
   ▼
NotificationPayload          纯数据：标题、正文、多行、MessagingStyle 消息、标志位
   │  IngestPipeline.process（core/ingest）
   ▼
IngestResult                 接受列表 + 拒绝清单（每条带 RejectReason）
   │  IngestRepository（ingest/data，单线程串行）
   ▼
RawMessageStore.insert       幂等写入（ID 是内容指纹）
   │
   ▼
StateFlow<IngestState>       → 自检页；将来是 M2 的输入
```

## 三、三个数据契约

第 1 周冻结，之后任何改动都要走 ADR。

### 1. `RawMessage`（M1 的出口）

| 字段 | 含义 | 为什么必须有 |
|---|---|---|
| `id` | 内容指纹（SHA-256） | 让重复通知天然幂等 |
| `sourcePackage` | 来源应用 | 允许列表、诊断统计 |
| `conversationKey` | 会话标识 | M2 判断上下文、指代消解 |
| `conversationTitle` | 会话显示名 | 界面展示、给用户核对 |
| `sender` | 发送者（可为 null） | 判断"谁答应了谁" |
| `text` | 原文 | 一切结论的可回链证据 |
| `receivedAtMillis` | 消息时间 | 相对时间解析的基准 |
| `channel` | 采集通道 | 可信度先验 |
| `confidence` | 0..1 | 低于 0.7 必须请用户确认 |
| `contentComplete` | 是否完整 | 被裁剪的内容不能当证据 |

### 2. `IngestContext`（规则的外部开关）

采集开关、允许应用集合、当前时间、时效窗口、自身包名。全部显式传入，管线无状态，因此可并发调用、可在测试里逐条构造。

### 3. `IngestState`（界面契约）

最近消息、今日/总计条数、各拒因计数、最近丢弃原因、最近异常。界面只读它，不直接碰数据库。

## 四、为什么 ID 用「内容 + 分钟桶」

同一条消息会以多种方式重复出现：系统补发、通知更新、无障碍与通知监听双通道。
把 `来源 + 会话 + 发送者 + 归一化文本 + 分钟` 做 SHA-256 之后：

- 同一分钟内的重复自然落到同一行 → `INSERT OR IGNORE` 即完成去重；
- 跨分钟的相同字面内容（"好的"、"收到"）仍然是两条 → 不吞正常对话。

代价：同一分钟内真的说了两遍同一句话，只会存一条。这个损失对"承诺"场景可以接受。

## 五、线程模型

`IngestRepository` 用**单线程执行器**串行处理所有采集：数据库写、计数、状态刷新。
通知回调是并发来的，但采集是低频写；串行化换来了不需要任何锁的简单性。

界面通过 `StateFlow` 被动接收，主线程永远不碰数据库。

## 六、扩展点（给 M2 的同学）

`IngestRepository.state.recent` 就是抽取层的输入。建议的接法：

```kotlin
// 新增 extract 模块，依赖 core
class CommitmentExtractor(...) {
    fun extract(message: RawMessage): ExtractionResult
}
```

`RawMessage.confidence < Confidence.CONFIRM_THRESHOLD` 的结果**不得**直接写入日历，
必须进入"待确认"队列 —— 这条约定写在 `Confidence` 的 KDoc 里，请勿绕过。
