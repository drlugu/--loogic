# 架构与数据流

## 一、四模块与依赖方向

```
┌──────────────────────────────────────────────────────────────┐
│  app        界面 / 分享入口 / 粘贴入口 / 自检页                │  只有 UI 与装配
├──────────────────────────────────────────────────────────────┤
│  ingest     Android 适配层                                    │  系统对象 → 纯数据
│             通知监听、无障碍、SQLite、设置、自检报告            │
├──────────────────────────────────────────────────────────────┤
│  core       纯 Kotlin                                         │  所有判断在这里
│             契约、采集管线、冲突检测、改约建议                  │
└──────────────────────────────────────────────────────────────┘

  tools:evaluator   独立的 JVM 命令行工具，**不在上面的依赖链上**
                    读 JSONL 标注与预测，算 P/R/F1 与字段命中率
```

依赖只能向下：`app → ingest → core`。`core` 模块的 `build.gradle.kts` 里没有 `com.android.library`，这是硬约束，靠构建脚本保证，不靠自觉。

`tools:evaluator` 刻意**不依赖 `core`**：它自带 `LabeledMessage` / `Prediction` 两个数据类。
理由是评测口径必须钉在"标注集与预测文件的格式"上，而不是钉在会持续演进的实现类型上 ——
否则重构 M2 的内部类型时，历史标注集与历史评测报告会一起失效。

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

## 三、M1 的三条契约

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

## 四、M2 的契约（承诺）

完整说明与取舍见 [ADR 0004](adr/0004-M2数据契约.md)。这里只列要点，供 M4/M5/M6 对接。

```kotlin
// core/commitment
data class Commitment(
    val id: String,
    val direction: CommitmentDirection,   // ME / OTHER / UNKNOWN（以手机使用者为参照）
    val owner: Owner,                     // Self / Person / Group / Unknown
    val what: String,                     // 事项，动宾短语
    val time: TimeExpr?,                  // 解析不出时为 null，并必须 needsConfirm
    val evidence: Evidence,               // 回链 M1：messageId + 原文 + 消息时间
    val confidence: Float,                // 0..1，不等于用户确认
    val needsConfirm: Boolean,            // 是否必须请用户确认
    val status: CommitmentStatus,         // 10 状态，见下
    val extractedAtMillis: Long,
    val condition: String? = null,
    val place: String? = null,
)

data class TimeExpr(
    val raw: String,                      // 原文表达，必须保留
    val baseMillis: Long,                 // 基准 = RawMessage.receivedAtMillis
    val baseSource: TimeBaseSource,       // 抽取阶段只允许 MESSAGE_RECEIVED
    val precision: TimePrecision,         // INSTANT/HOUR/HALF_DAY/DAY/RANGE/VAGUE
    val startMillis: Long?,               // VAGUE 时必须为 null
    val endMillis: Long?,                 // VAGUE 时必须为 null
    val isDeadline: Boolean,
)
```

三条不可绕过的规则：

1. **模糊时间不生成日期**：`precision == VAGUE` 时区间必须为空，原文留在 `raw`。
2. **时间锚定消息**：`baseMillis` 取消息接收时间，禁止用系统当前时间。
3. **未确认不写日历**：`CANDIDATE` / `PENDING_CONFIRM` / `NEEDS_EDIT` 没有通往 `SCHEDULED` 的边；
   `withStatus(SCHEDULED)` 还会额外要求"时间已解析"且"无待确认项"；M4 写日历前调用
   `Commitment.isReadyForCalendar`。

与 M3 的衔接：`TimeExpr` 与 M3 的 `TimeBlock` 同为左闭右开（点为 `start == end`）。
**截止不占用时间**：`CommitmentScheduleMapper.toOccupancyBlock` 对截止返回 null，
截止只通过 `toDeadlineBlock` 产出零时长块。时间语义完整规则（精度、DAY 的多种表达、截止窗口、时区）
见 [M2 时间语义](m2-时间语义.md)，映射与陷阱见 ADR 0004 第 7 节。

评测词汇：M6 的标注/预测自 `schemaVersion = 2` 起使用 `ME` / `OTHER` / `UNKNOWN`，
历史 `I_PROMISED` / `THEY_PROMISED` 由评测工具读入时归一兼容。

## 五、为什么 ID 用「内容 + 分钟桶」

同一条消息会以多种方式重复出现：系统补发、通知更新、无障碍与通知监听双通道。
把 `来源 + 会话 + 发送者 + 归一化文本 + 分钟` 做 SHA-256 之后：

- 同一分钟内的重复自然落到同一行 → `INSERT OR IGNORE` 即完成去重；
- 跨分钟的相同字面内容（"好的"、"收到"）仍然是两条 → 不吞正常对话。

代价：同一分钟内真的说了两遍同一句话，只会存一条。这个损失对"承诺"场景可以接受。

## 六、线程模型

`IngestRepository` 用**单线程执行器**串行处理所有采集：数据库写、计数、状态刷新。
通知回调是并发来的，但采集是低频写；串行化换来了不需要任何锁的简单性。

界面通过 `StateFlow` 被动接收，主线程永远不碰数据库。

## 七、扩展点（给 M2 的同学）

`IngestRepository.state.recent` 就是抽取层的输入，契约已在第四节冻结。建议的接法：

```kotlin
// 在 core/commitment 的契约之上实现，不新增独立模块
class CommitmentExtractor(...) {
    fun extract(message: RawMessage): ExtractionResult   // 内部产出 Commitment
}
```

三条纪律：

1. 抽取结果的时间一律用 `RawMessage.receivedAtMillis` 作基准（`TimeExpr.baseMillis`），
   不要取系统当前时间；
2. 拿不准就置 `needsConfirm = true`，让用户决定，不要猜；
3. 无论结果如何都要带 `Evidence`，指回 `messageId` 与原文。
