# 更新记录

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)。

## [Unreleased]

### 新增
- **M2 数据契约（ADR 0004）**：`Commitment` / `TimeExpr` / `Owner` / `Evidence` / `CommitmentStatus` 状态机 /
  `CommitmentValidator` / `ConfirmPolicy`，`CommitmentScheduleMapper`。
  - 时间表达把「模糊不生成日期」「以消息接收时间为基准」写成构造期约束；
  - 状态机保证未确认状态没有通往「已写入日历」的边，`withStatus(SCHEDULED)` 再要求时间已解析且无待确认项；
  - 方向与责任人分离，四类组合规则由校验器判定并报出，不丢数据。
- **时间语义冻结（docs/m2-时间语义.md）**：精度形状、DAY 五种表达（整天窗口 vs 截止点 vs 相对窗口）、
  跨日范围左闭右开、时区提案。
- **评测词汇统一（方案 A）**：标注/预测 `schemaVersion = 2` 使用 `ME/OTHER/UNKNOWN`；
  `DirectionVocabulary` 读入时兼容历史 `I_PROMISED/THEY_PROMISED`，无法识别判错。
- **仓储层测试（T-8）**：app 引入 Robolectric 4.14.1，新增 `CommitmentStoreTest`（9 条）与
  `CommitmentRepositoryTest`（22 条），覆盖 SQLite 读写、时间/责任人字段映射、确认状态机、
  改时间、忽略/删除/清空；android-all 由 Gradle 依赖管理并离线读取，不写用户目录。
- **日历事件时间映射（T-3/T-6）**：全天事件按 UTC 日期还原到本机时区；读取系统日历改用
  `CalendarContract.Instances`，重复事件由系统展开。
- **开机恢复提醒（T-1）**：抽成可测 `ReminderRestorePlanner`，恢复时使用用户设置的提醒提前分钟数。

### 变更
- **时间语义定稿（T1-R3）**：`TimeExpr` 增加必填 `parseZoneId`（IANA ID，构造期校验，无效不回退）；
  截止与形状正交——`isDeadline` 允许 `INSTANT`（精确截止）与 `RANGE`（截止窗口），
  取消"截止必须是点"的限制；新增 `isPoint` / `occupiesTime` / `deadlineMillis` 与 `instant()` / `deadlineAt()` / `deadlineWindow()` 工厂。
- **截止不再用 23:59:59.999**：截止一律取"不可越过的边界时刻"（周五前 → 周六 00:00），窗口统一左闭右开。
- **Mapper 拆分为两个入口**：`toOccupancyBlock`（日程占用，截止返回 null 显式拒绝）与
  `toDeadlineBlock`（截止点，截止窗口取右边界），避免把截止窗口误判成占用时段。
- `TimeExpr` 窗口语义由闭区间改为**左闭右开**（与 M3 一致）。
- `ConflictDetector`：`minOverlapMillis` **不再过滤瞬时点冲突**（普通区间行为不变）。
- `TimeBlock.overlaps()` 两个重载标记 `@Deprecated`（方案 B），仅保留左闭右开语义；
  `RescheduleAdvisor` 内部改用私有 `occupies()`，生产代码不再调用弃用 API。
- 更正：T1-R 判断「`overlaps()` 与检测器在起点结论相反」有误 —— 扫描线先清理 `end <= start`，
  两者当前边界结论一致，已用一致性矩阵测试固定。

### 修复
- **确认后不写日历（T-8，严重）**：`confirm()` 用 `PENDING_CONFIRM` 状态的副本构造日历事件，
  而工厂只接受 `CONFIRMED/SCHEDULED`，事件恒为 null——所有带时间承诺点「确认」都只变成
  `ConfirmedOnly`，从不写日历、不排提醒。改为先流转 `CONFIRMED` 再构造，成功后再转 `SCHEDULED`。
- **重复写入日历（T-2）**：`confirm()` 增加状态防护；`updateTime()` 对已排期承诺明确拒绝。
- **提醒恢复阻塞主线程（T-10）**：`ReminderRestoreReceiver` 改用 `goAsync()` + 后台线程读库并排闹钟。
- **确认页主线程做数据库/日历操作（T-10）**：确认/改时间/忽略/删除统一派发到 IO 线程。
- **清空承诺遗留孤儿日历事件（T-10）**：`CommitmentRepository.clearAll()` 先删除系统日历事件与提醒。
- **系统日历全天事件时区错误（T-3）**：`CalendarEventTimeMapper` 修复 UTC 零点偏移。
- **`ReminderRestoreReceiver` 忽略用户提醒提前量（T-1）**：改为读取 `AppPreferences.reminderMinutes()`。
- **冲突弹窗吞错误（T-4）**：仍然写入失败时展示具体原因。
- **重复事件冲突漏报（T-6）**：改用 Instances 查询，重复日程按实例参与冲突检测。
- **时区固定（T-10）**：`SystemCalendarReader` 改为每次查询动态读取用户/设备时区。
- **重复点击当前页签重建 Fragment（T-10）**：MainActivity 忽略同一页签的重复选择。
- **抽取管线重复投喂（T-13）**：`process()` 增加互斥串行化与进程内消息去重，列表刷新不再重复抽取/查库；
  抽出可同步测试的 `processBlocking()`，新增 4 条测试（幂等、闲聊标记、库内已处理、并发只跑一轮）。
- **修改提醒提前量后旧闹钟不更新（T-14）**：新增 `CommitmentRepository.rescheduleReminders()`，
  设置变更后取消并重排所有已排期提醒；新增测试验证 30→60 分钟重排结果。
- **数据库升级会静默删表（T-14）**：`CommitmentStore.onUpgrade` 改为抛错要求显式迁移，
  避免未来版本升级时清空用户承诺；新增测试验证升级不删数据。
- **点提醒通知没有落地页（T-15）**：`MainActivity` 读取提醒通知里的承诺 ID，冷启动与前台 `onNewIntent`
  都直接切到日历页（提醒只对已写入日历的承诺生效）；新增 3 条 Robolectric Activity 测试。
- **抽取只依赖采集页可见（T-16）**：`MainActivity.onResume` 把最近原始消息补投给抽取管线，
  分享/粘贴后停留其它页签也能及时抽取；新增 Robolectric 集成测试（落库→回前台→抽取完成）。
- **用户输入无长度上限（T-16）**：新增 `UserInputPolicy`，分享/粘贴超过 5000 字符时明确提示，
  不静默截断；新增 3 条边界测试。
- **材料数字易过期（T-16）**：新增 `tools/check-materials.py`，从测试 XML 统计当前数字并与
  `docs/materials/` 中的声明比对，CI/提交前可一键校验。
- **通知点击未定位到具体安排（T-17）**：日历页按承诺 ID 滚动定位（`CalendarLocator` 纯函数 +
  页面参数传递），新增 3 条定位单测与 1 条 Activity 传参测试。
- **进程内去重集合无上限（T-17）**：`seenMessageIds` 改为有界缓存（默认 2000、可注入上限），
  满时淘汰最旧；被淘汰消息回落数据库查重，新增上限测试。
- **材料校验接入 CI（T-17）**：`android-ci.yml` 单元测试后执行 `python3 tools/check-materials.py`。
- **自检报告导出泄露聊天内容（T-18，隐私）**：`DiagnosticsReport` 曾包含最近 10 条消息的会话名、
  发送者与 40 字正文；现改为只保留来源应用/通道/时间/正文长度/完整度/可信度等元数据，
  并在分享前弹窗说明「不含原文」由用户确认；新增 2 条隐私约束测试（断言报告不含原文/发送者/会话名）。
- **隐私文档与实测说明同步（T-18）**：`docs/权限与隐私.md` 与 `docs/m1-消息接入.md` 更新导出报告口径；
  `docs/materials/README.md` 增加套官方模板前终检清单。
- **逐条消息解析可能整条丢失（T-19，平台兼容）**：API 33+ 的 `getParcelableArray(key, Bundle::class.java)`
  会把底层数组强转为 `Bundle[]`，当通知把 `EXTRA_MESSAGES` 存成 `Parcelable[]` 时抛 `ClassCastException`，
  被通知服务吞掉后整条通知静默丢弃；改为统一读 `Parcelable[]` 再逐个过滤 Bundle。
  新增 7 条 `NotificationPayloadFactoryTest` 覆盖标题/会话名优先级、两种 sender 类型、汇总/常驻标记与会话标识。
- **「清空原文」语义不清（T-19）**：清空只删原始消息，已抽取的承诺（含原文引用）仍在；清空对话框与
  `docs/权限与隐私.md` 明确写出该边界，避免用户误以为数据已全部删除。
- **双通道去重边界未文档化（T-20）**：新增 `IngestPipelineDualChannelTest` 2 条，固定「同一分钟双通道
  同 ID、跨分钟桶不同 ID」的行为；`docs/m1-消息接入.md` 已知限制补充时间桶边界与无障碍会话键退化说明。
- **确认失败提示不准确（T-20）**：缺少日历权限时提示「需要日历权限才能写入」，不再统一显示「写入失败」；
  演示模式提示改为「已提交 3 条（重复内容会自动去重）」，避免重复点击时误导。
- **采集页原文可被截图泄露（T-21）**：新增「遮挡原文」开关（`AppPreferences.hideMessageText` +
  `MessagePrivacy.preview`），开启后最近消息列表只显示长度；新增 5 条设置/遮挡测试。
- **真机验证项分散（T-21）**：新增 `docs/真机验证清单.md`，合并 E1–E6、日历写入/提醒/RRULE/Doze、
  界面、性能、隐私项，可逐项打勾并记录证据。
- **消息 ID 时区依赖未证实（T-21）**：新增测试固定「分钟桶只依赖绝对毫秒、与默认时区无关」。
- **遮挡范围不足（T-22）**：开启「遮挡原文」时同时隐藏会话名与发送者（原只遮正文），
  `MessagePrivacy` 新增两个纯函数与 2 条测试。
- **真实标注集采集流程缺失（T-22）**：新增 `docs/真实标注集采集流程.md` 与
  `tools/export-labeling-skeleton.py`（从 debug 包拉取的 `loogic_ingest.db` 生成 schemaVersion=2 骨架，
  含 `--self-test`）；`.gitignore` 排除真实标注文件，防止聊天原文误提交。
- **通知授权撤销引导（T-22）复核**：采集页已有「未开启 + 去开启」入口且 `onResume` 重新读取授权状态，
  无需额外改动（仅记录结论）。
- **评测闭环缺少预测导出（T-23）**：新增 `:tools:evaluator:runPredictor`，把标注文本交给规则抽取器
  输出 evaluator 可读的 `predictions-*.jsonl`；标注 schema 增加可选 `receivedAt` 作为相对时间解析基准
  （缺失时必须 `--base-time`，拒绝当前时间兜底）；骨架导出脚本同步生成该字段。
- **CI 增强（T-23）**：新增标注骨架工具自检、预测导出 + 评测闭环两步；本地对 12 条合成样例得到
  P 57.1% / R 80.0% / F1 66.7%（仅合成样例，不代表真实准确率）。
- **问句被误抽为承诺（T-24，规则缺陷）**：分句把问号当分隔符切掉后，「这周日一起吃个饭？」被误判为陈述句
  而产出承诺；改为同时检查段尾问号，新增回归测试。
- **「答复」漏抽（T-24，词表缺口）**：动作线索词表缺少「答复」，「我三天内给你答复」漏抽；补入并加测试。
- **评测基准不可复现（T-24）**：`sample-labels.jsonl` 补 `receivedAt`，预测器优先按样本基准解析相对时间；
  CI 去掉 `--base-time`。修正后合成样例闭环提升到 P 71.4% / R 100% / F1 83.3%（仍仅代表合成样例）。
- **评测口径未写清（T-25）**：`docs/标注与评测.md` 增加指标细则与已知差异（what 严格匹配、时间重叠覆盖率、
  截止 23:59 与次日 00:00 口径差异、方向仅真正例）；宽松口径必须同时报严格值。
- **材料一致性校验覆盖不足（T-25）**：`check-materials.py` 增加项目名、作废 B 方案描述、debug APK 大小三项检查；
  CI 调整为先构建 APK 再校验。六份材料补项目名/赛题头，更新过期的 APK 大小与更新时间。
- **已排期承诺无法在 App 内删除（T-26）**：日历页新增「删除」入口，确认后同步删除系统日历事件、
  App 提醒与本地记录；`CommitmentRepository.delete()` 返回是否存在，UI 提示「已删除/未找到」；
  删除走 IO 线程。扩展删除用例断言返回值。
- **合成标注夹具时间口径不一致（T-27）**：s01/s06/s09 的基准与截止表示改为项目约定（次日 00:00 / +72h），
  `sample-predictions.jsonl` 同步；合成样例时间字段准确率 40%→80%。
- **「周几 + 时刻」解析缺口（T-27，已记录未实现）**：`下周三下午三点` 暂不支持（截止规则「周五前」是独立实现）；
  已在 `docs/m2-时间语义.md` 第八节记录扩展前置条件，属契约修订任务。
- **周几/星期日期解析（T-28，契约修订）**：`DateRules` 支持 `下周X`/`本周X`/这周X`/裸 `周X` 日期解析，
  已经过去的周几不猜（`AMBIGUOUS_WEEK`）；`下周三下午三点` 可解析为 HOUR 窗口。更新冻结测试与
  timebench 语料 t14；新增 3 条测试；合成标注时间字段 80%→100%（P/R/F1 不变，仍仅代表合成样例）。
- **抽取候选与标注口径差异未说明（T-29）**：新增 2 条测试锁定「请求/提醒当前仍产出候选」的行为；
  `docs/标注与评测.md` 6.4 记录两条处理路径与「合成 F1 只代表候选质量」的限制，等待产品口径决策。
- **请求/提醒口径决策（T-30）**：采用路径 2——保留候选生成、不做硬过滤；严格 `isCommitment` 指标作为
  最终承诺质量口径，材料引用标注「候选级」；后续降噪优先在 UI 层做低置信候选折叠。
- **M1 采集仓库无测试（T-30）**：新增 6 条 Robolectric 测试覆盖通知入库/丢弃原因/用户输入/保留清理/清空/
  同步读取；顺带加固两个异步测试的轮询超时与状态等待，消除 release 变体偶发超时。
- **M1 采集库 SQLite 无测试且升级静默 no-op（T-31）**：新增 7 条 Robolectric 测试覆盖字段往返、幂等写入、
  倒序/条数、时间点统计、按保留期清理、清空；`SqliteRawMessageStore.onUpgrade` 改为抛错要求显式迁移。
- **状态流/装配入口/分享输入缺少测试（T-32）**：新增 5 条测试——`refresh()` 承诺与日历事件发布（含提醒时刻）、
  `IngestRuntime` 单例与 reset、`ShareCaptureActivity` 空/超长输入不落库不关页。
- **权限状态与遮挡展示缺少测试（T-33）**：新增 6 条 `PermissionState` 测试（通知/无障碍授权读取与设置页 Intent）
  和 3 条 `MessageAdapter` 测试（真实 item 布局上验证原文/会话名/发送者遮挡与裁剪提示）。
- **App 内提醒缺少测试（T-34）**：新增 6 条 `ReminderScheduler` 测试（精确排期/过去不排期/取消/去重/
  降级窗口/渠道）和 5 条 `ReminderReceiver` 测试（通知标题/落地页/权限短路/通用文案）。
- **页签状态缺少测试（T-35）**：新增 3 条 `MainActivityStateTest`（页签切换、重复点击不重建、Activity 重建后
  保持当前页签），确认既有导航与状态恢复实现无缺陷。
- **采集页流程缺少 View 层测试 / 装配上下文隐患（T-36）**：新增 5 条 `CaptureFragmentTest`（演示、隐私开关、
  导出确认且报告无原文、清空确认、粘贴保存）；修复 `IngestRuntime` 在 applicationContext 变化后仍复用旧容器、
  导致写库静默失败的隐患。
- **待确认页流程缺少 View 层测试（T-37）**：新增 6 条 `ConfirmFragmentTest`（列表展示、忽略、删除、
  截止任务确认免权限、无权限不静默写入、改时间入口）。
- **日历页流程缺少 View 层测试（T-38）**：新增 4 条 `CalendarFragmentTest`（空态、已排期展示、删除确认并同步
  移除本地记录与日历事件、权限横幅与恢复），用 `FakeCalendarProvider` 走通「抽取→确认写日历」。
- **通知监听链路缺少端到端测试（T-39）**：新增 5 条 `NotificationListenerIngestTest`（通知回调→解析→规则→落库、
  汇总/非允许应用丢弃原因、空通知与断连不崩溃）；同时修正测试隔离导致的 `SQLITE_BUSY`。
- **无障碍备用通道时间戳错误（T-40，真实缺陷）**：`AccessibilityEvent.eventTime` 是 uptime，旧实现直接当
  `postedAtMillis` 导致消息被管线按过期丢弃、备用通道整体失效；新增 `AccessibilityEventTime` 换算并补 7 条测试
  （换算边界 + 端到端入库 + 关闭/非法事件）。
- **双通道去重缺少端到端验证（T-41）**：新增 4 条 `DualChannelDedupeTest`（通知先到/无障碍先到/同通知重复/
  跨分钟不去重），并修正测试隔离造成的 `SQLITE_BUSY`。
- **候选噪音（T-42）**：待确认页低置信候选（<0.75）默认折叠，按钮显示条数并可展开/收起；只改展示不改抽取语义，
  新增 3 条 View 测试固定行为。
- **保留期只在启动时清理 / 关停不等队列（T-43）**：`IngestRepository` 写入时顺带清理过期原文（默认每小时节流一次），
  `shutdown()` 等待排队任务收尾，避免容器重建时 SQLite 互抢；新增 3 条测试并更新隐私文档清理时机。
- **采集设置与权限读取缺少测试（T-44）**：新增 6 条 `IngestSettingsTest`（默认值/持久化/允许列表/保留天数边界/
  键名契约）和 3 条 `CalendarPermissionsTest`（读写权限必须同时具备）。
- **文档数字与链接缺少自动校验（T-45）**：新增 `tools/check-docs.py`（开发日志/接入文档测试数字、CI 引用的
  工具与数据集文件、README/CHANGELOG/docs 相对链接），并接入 CI「文档一致性」步骤。
- **冲突弹窗与分享入口缺少测试（T-46）**：新增 `ConfirmFragmentConflictTest` 2 条（冲突时强制写入/取消保持待确认）
  和 `ShareCaptureActivityTest` 2 条正向用例（有效文本保存并被取消不保存），共 4 条。
- **文档校验不覆盖材料齐全性与工具链版本（T-47）**：`check-materials.py` 增加六份材料存在性检查；
  `check-docs.py` 增加版本一致性检查（AGP/Kotlin/Gradle/JDK/API/Robolectric 从构建配置读取后比对材料声明）。
- **方向判断把「我给你答复」误判为对方承诺（T-48，真实缺陷）**：句首第一人称时优先判我方承诺；
  合成评测方向字段 60%→80%，新增 1 条回归测试。
- **自检报告内容缺少测试（T-49）**：新增 4 条 `DiagnosticsReportContentTest`（排查顺序、丢弃原因与提示、
  最近消息 10 条上限、允许列表为空展示），与隐私约束测试互补。
- **已处理消息标记无界增长（T-50）**：`processed_messages` 新增按保留期（30 天）批量清理，抽取后按天节流执行；
  新增 2 条测试并在隐私文档补充标记存储与保留期说明。
- **用户可见文案硬编码（T-51）**：确认页/待确认列表/提醒通知的中文收敛到 `strings.xml`（含冲突弹窗、时长选项、
  未知责任人、提醒默认标题），数据层与报告层文案保持原样。
- **路线图与技术债过期（T-52）**：`docs/roadmap.md` 更新板块状态、里程碑完成情况、已知技术债与「当前状态快照」，
  修正「仓储层无自动化测试」等过期描述。
- **已确认但不写日历的承诺在 UI 中不可见（T-53，产品缺口记录）**：截止/点事件确认后状态为 `CONFIRMED`，
  但两个列表都不包含它，确认后从界面消失；已记入路线图待产品决策，未擅自改状态机。
- **未来时间戳未被防御（T-54）**：通知投递时间/消息自带时间戳晚于当前时间时统一收敛到 now，避免消息永远排最前
  且保留期清理不掉；新增 2 条 core 测试，并修正双通道去重用例的构造方式。
- **系统日历查询异常会阻断确认（T-55）**：`confirm()` 的系统日历冲突查询包进 `runCatching`，Provider 崩溃时按
  「无系统冲突」继续；新增故障注入测试（抛 SQLiteException 仍能成功确认并写日历）。
- **通知权限请求路径缺少测试（T-56）**：新增 2 条 `MainActivityPermissionTest`（未授权启动即请求/已授权不重复请求），
  固定提醒可显示的前置权限行为。
- **长期无新消息时过期原文不清理（T-57）**：`IngestRepository.refresh()` 也执行节流保留期清理；新增 1 条测试，
  隐私文档清理时机同步为「启动 / 写入 / 回前台刷新」。
- **写日历失败被误报为缺权限（T-58）**：权限已具备但插入失败时改为「写入系统日历失败」提示（Provider 不可用/
  权限被撤销），状态保持待确认；新增/调整 2 条测试。
- **今日计数与注入时钟不一致（T-59）**：`IngestRepository.publish()` 的「今日零点」改由传入时钟推导，保证
  `todayCount` 与状态其它字段同口径；新增 1 条注入时钟测试。
- **长期无新消息时已处理标记不清理（T-60）**：`CommitmentRepository.refresh()` 也执行按天节流的标记清理；
  新增 1 条测试（旧标记删除、保留期内保留）。
- **遮挡字数对 emoji 不准（T-61）**：`MessagePrivacy.preview()` 改用 `codePointCount` 统计用户感知字符数，
  emoji 显示「1 字」而不是 UTF-16 的 2 字；新增 1 条测试。
- **材料 05 执行日期与计划口径过期（T-62）**：core/timebench 真实数据日期更新为 2026-12-05；「200 条标注集」
  改为「尚未采集（计划）」并注明当前仅 12 条合成样例，避免与「不以计划冒充结果」纪律冲突。
- **待确认条目提示空白色条（T-63）**：`CommitmentAdapter` 显示核对提示时补上文案（此前只设可见、未设文字），
  并加强对应断言。
- **已确认但不写日历的承诺从界面消失（T-64，T-53 缺口）**：确认后的截止/点事件追加在待确认列表末尾，
  标注「已确认」、可删除，确认/改时间/忽略按钮禁用；新增 2 条 View 测试，状态机未改。
- **缺少提交前统一核对入口（T-65）**：新增 `docs/最终验收核对清单.md`（测试门禁/材料状态/验收证据/隐私边界/
  未验证项/提交边界），README 文档索引同步并移除过期表述。
- **材料数据集条数可能过期（T-67）**：`tools/check-docs.py` 新增 7 处数据集条数声明校验（时间语料 / 抽取语料 /
  合成标注与 `datasets/` 实际行数比对）。
- **编辑后候选重新被折叠隐藏（T-68）**：低置信折叠条件改为「低置信且仍需确认」，用户手动改过时间的候选
  始终可见；新增 1 条 View 测试。
- **会话标识回退通知 id 导致拆散会话（T-69）**：`NotificationPayloadFactory` 会话标识改为 tag → group →
  key 的 tag 段 → 原始标题 → 包名，不再用随消息变化的通知 id、“未知会话”占位也不再当会话标识；新增/更新 2 条测试。
- **最近消息时间跨天不可区分（T-71）**：自检页时间列当天显示 `HH:mm`、非当天显示 `MM-dd HH:mm`（新增
  `MessageTimeFormatter` 与 3 条测试）；顺带修复 `CalendarFragmentTest` 一处渲染时序偶发失败。
- **时间占位文案硬编码（T-72）**：`TimeFormatter` 的「时间待补充 / 时间不确定 / 全天」改用 strings.xml
  （其中两条原本是无人引用的死资源），`CommitmentAdapter` 传 context；测试改为 Robolectric 加载资源。
- **存在未引用资源（T-73）**：删除 4 条死字符串，新增 `tools/check-unused-strings.py` 并接入 CI，
  检查 strings/arrays/dimens/colors 是否都被引用（当前 115 个资源全部有引用）。
- **lint 可修告警未清理（T-74）**：两处字符串拼接改用资源占位符、`AppPreferences` 改用 KTX `edit {}`、
  删除不可达的 `SDK_INT < O` 分支、进程级单例加注解说明；warning 19 → 11（其余为依赖版本提示）。
- **材料模块小计可能漏改（T-75）**：`check-materials.py` 新增 05 文档 9 处「模块小计/合计表」校验，
  与各模块 XML 实际去重用例数逐一比对。

### 计划
- 真机验证（M1 通知接入、M4 日历写入/提醒、M5 界面交互）
- 真实标注集采集与评测数字回填（材料 2/5 定稿）
- 六份材料套用官方模板与交叉校对

## [0.2.0] - 2026-11-22

### 新增
- **对账与冲突（M3）**：
  - `ConflictDetector`：左闭右开区间、扫描线检测、严重程度分级（不可动 / 高优先级 / 覆盖过半升一级）、瞬时截止点单独处理；
  - `RescheduleAdvisor`：冲突后给两个候选时段，每日只取最优，避开已占用与已过时间，可配置可安排时段与周末策略。
- **评测脚手架（M6）**：
  - `tools/evaluator`：JSONL 标注集与预测对比，输出精确率/召回率/F1、方向/事项/时间字段命中率、分来源统计；
  - 时间判对采用「重叠覆盖率」而非字符串或 IoU，避免等长平移被误判；
  - 支持 `--min-f1/--min-recall/--min-precision` 阈值，未达标以退出码 1 结束（CI 用）；
  - 标注 schema、合成样例、`docs/标注与评测.md` 判定口径与流程。

## [0.1.0] - 2026-11-22

### 新增
- **工程底座（M7）**：三模块分层（`core` / `ingest` / `app`）、Gradle 版本目录、GitHub Actions CI、Android Lint、ADR 三篇、贡献指南。
- **消息接入（M1）**：
  - 通知监听主通道，支持 `MessagingStyle` 逐条消息与 `InboxStyle` 多行；
  - 无障碍补全通道，仅订阅通知事件、不读界面控件树；
  - 系统分享入口与手动粘贴入口；
  - 内容指纹 ID 实现幂等去重；可信度分级；内容截断标记；
  - SQLite 本地持久化（单表三索引，保留天数自动清理）；
  - 采集自检页：授权状态、今日/合计/丢弃计数、消息列表、导出报告、一键清空。
- **隐私**：不申请 INTERNET 权限；关闭系统备份；默认最小来源列表。

### 已知问题
- 真机实测未执行，`docs/m1-消息接入.md` 的实测表待填。
- `targetSdk` 仍为 35，升级到 36 需配合 edge-to-edge 适配（见路线图技术债）。
