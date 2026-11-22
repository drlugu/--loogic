package cn.edu.csu.loogic.core.commitment.assembly

/**
 * 抽取器接口（T3-P1 兼容层）：每个草案自带时间片段。
 *
 * T3-P2 起，正式接口是 [BindingExtractor]（事项与时间分开）；
 * 本接口保留用于把旧草案转成新模型：[asBindingExtractor]。
 */
fun interface DraftExtractor {
    fun extract(input: ExtractionInput): List<ExtractionDraft>
}

/** 把"草案列表"适配成"独立事项 + 独立时间片段"。 */
fun DraftExtractor.asBindingExtractor(): BindingExtractor = BindingExtractor { input ->
    val drafts = extract(input)
    ExtractionOutput(
        items = drafts.map { draft ->
            ItemDraft(
                what = draft.what,
                quote = draft.quote,
                itemSpan = draft.itemSpan,
                confidence = draft.confidence,
                direction = draft.direction,
                owner = draft.owner,
                condition = draft.condition,
                place = draft.place,
            )
        },
        timeSpans = drafts.mapNotNull { draft ->
            val span = draft.timeSpan ?: return@mapNotNull null
            TimeSpanDraft(
                timeText = draft.timeText ?: span.slice(input.text),
                quote = draft.quote,
                timeSpan = span,
                confidence = draft.confidence,
            )
        },
    )
}

/** 一次装配运行的结果。时区失败发生在装配之前，因此单独成一类。 */
sealed interface AssemblyRunResult {
    data class Completed(val result: AssemblyResult) : AssemblyRunResult
    data class ZoneUnavailable(val reason: ZoneFailureReason) : AssemblyRunResult
}

/**
 * 装配管道：时区准备 → 抽取 → 装配。
 *
 * 顺序本身就是规则：**时区不合法时，抽取与解析都不发生**，更不会生成 CANDIDATE。
 */
class AssemblyPipeline(
    private val zoneResolver: ZoneResolver,
    private val extractor: BindingExtractor,
    private val assembler: CommitmentAssembler = CommitmentAssembler(),
) {

    constructor(
        zoneResolver: ZoneResolver,
        extractor: DraftExtractor,
        assembler: CommitmentAssembler = CommitmentAssembler(),
    ) : this(zoneResolver, extractor.asBindingExtractor(), assembler)

    fun prepare(message: MessageForAssembly, userZoneOverride: String? = null): AssemblyPreparationResult {
        require(message.messageId.isNotBlank()) { "消息缺少 messageId" }
        require(message.text.isNotBlank()) { "消息缺少文本" }
        require(message.receivedAtMillis > 0L) { "消息时间无效：${message.receivedAtMillis}" }

        return when (val zone = zoneResolver.resolve(userZoneOverride)) {
            is ZoneResolution.Available -> AssemblyPreparationResult.Ready(
                ExtractionInput(
                    messageId = message.messageId,
                    text = message.text,
                    receivedAtMillis = message.receivedAtMillis,
                    sender = message.sender,
                    conversationKey = message.conversationKey,
                    sourcePackage = message.sourcePackage,
                    zoneId = zone.zoneId,
                ),
            )

            is ZoneResolution.Unavailable -> AssemblyPreparationResult.ZoneUnavailable(zone.reason)
        }
    }

    fun process(
        message: MessageForAssembly,
        nowMillis: Long,
        userZoneOverride: String? = null,
    ): AssemblyRunResult {
        val prepared = prepare(message, userZoneOverride)
        return when (prepared) {
            is AssemblyPreparationResult.ZoneUnavailable -> AssemblyRunResult.ZoneUnavailable(prepared.reason)
            is AssemblyPreparationResult.Ready -> {
                val drafts = extractor.extract(prepared.input)
                AssemblyRunResult.Completed(assembler.assemble(prepared.input, drafts, nowMillis))
            }
        }
    }
}
