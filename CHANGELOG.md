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

### 计划
- M2 承诺判定与时间归一化
- M4 写入系统日历、提醒
- 仓储层集成测试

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
