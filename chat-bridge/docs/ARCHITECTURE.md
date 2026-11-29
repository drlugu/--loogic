# chat-bridge 架构设计

> 独立项目；本文只描述设计，不包含实现代码。  
> 相关：`SOURCE_ANALYSIS.md`（第三方能力）、`INTEGRATION_SPEC.md`（接口/数据模型）、`SUBAGENT_TASKS.md`（拆工）。

---

## 1. 目标与非目标

### 目标

用户在一个页面完成：

```text
预选 QQ/微信会话
→ 一键触发导出
→ 自动抽取待办
→ 预览/编辑/去重/冲突
→ 确认写入日历
→ 自动清理原始导出、截图、临时数据库
```

### 非目标

- 不替用户扫码登录 QQ/微信
- 不直接解析 QQ/微信数据库
- 不把 QCE/NapCat 源码静态链接进主程序
- 不自动把 LLM 结果写进日历（必须确认）
- 不支持微信 4.0.x 的 `wechat-chat-export`
- 不做公开 SaaS；本地单用户工具

---

## 2. 进程拓扑

```text
┌─────────────────────────────────────────────────────────────┐
│ chat-bridge 单页 UI (localhost)                             │
│ 来源/会话/时间范围/一键同步/候选/清理                        │
└───────────────────────┬─────────────────────────────────────┘
                        │ HTTP (localhost)
┌───────────────────────▼─────────────────────────────────────┐
│ chat-bridge 控制服务 (Python/Node 均可)                     │
│  config / orchestrator / adapters / pipeline / cleanup      │
└───────┬───────────────────────────────┬─────────────────────┘
        │ 本地 HTTP /api                 │ 子进程 CLI
┌───────▼───────────────┐       ┌───────▼─────────────────────┐
│ QCE sidecar           │       │ wechat-chat-export sidecar  │
│ NapCat + QQNT + Rust  │       │ Python CLI + SQLCipher      │
│ 127.0.0.1:40653       │       │ wechatauto-replica          │
└───────┬───────────────┘       └───────┬─────────────────────┘
        │                               │
        ▼                               ▼
 outputs/chat-exports/qq/<run>/   outputs/chat-exports/wechat/<run>/
        └───────────────┬───────────────┘
                        ▼
             统一 Conversation/Message
                        ▼
        chat_import → LLM/规则 → 候选 → 预览
                        ▼
             用户确认 → 日历 API
                        ▼
          chat_cleanup 白名单删除原始/temp
```

**关键边界**

- QCE 和微信导出器是**第三方独立进程**；控制服务只通过 API/CLI 调用。
- 账号登录、扫码、版本兼容由 sidecar 自己负责；控制服务只显示状态/错误。
- 原始聊天不进入数据库；只在导出目录/内存中短暂存在。
- 清理在写入成功后执行；失败要重试并保留可见错误。

---

## 3. 模块划分

```text
chat-bridge/
├─ src/
│  ├─ server.py                 # 控制服务/静态页面/HTTP API
│  ├─ config.py                 # sources/chats/时间范围/清理配置
│  ├─ orchestrator.py           # 一键运行状态机
│  ├─ adapters/
│  │  ├─ base.py                # ChatAdapter 协议
│  │  ├─ qce.py                 # QCE HTTP 客户端
│  │  └─ wechat.py              # 微信 CLI 适配器
│  ├─ pipeline/
│  │  ├─ normalize.py           # 第三方 JSON → Conversation/Message
│  │  ├─ extract.py             # 在线→Ollama→规则；可复用旧模块
│  │  └─ calendar.py            # 写日历/冲突/去重
│  └─ cleanup.py                # 白名单清理
├─ web/                         # 单页 UI（无框架或轻框架）
├─ tests/                       # mock adapter + fixtures
├─ vendor/                      # 只读第三方源码快照
├─ docs/
└─ outputs/                     # 运行时；git ignore
```

> 旧项目 `digital_human_chatbot` 已有 `chat_import/chat_extract/chat_cleanup/timetable_store`，新项目可以：
> - 以 `CHAT_CORE_ROOT` 引用旧模块（快速 MVP），或
> - 复制这几个自有模块到 `src/pipeline/`（更独立，但需同步维护）。
>
> 不能复制第三方 QCE/微信导出器代码进主服务。

---

## 4. 单页 UX

```text
┌───────────────────────────────────────────────────────────────┐
│ 聊天 → 待办        QQ: 就绪 / 微信: 需登录        [设置]     │
├──────────────────────────┬────────────────────────────────────┤
│ 来源与已选会话            │ 本次运行                          │
│                          │                                    │
│ [QQ] 示例账号                │ 时间范围：[最近7天 ▾]             │
│  ☑ 项目群                │ [一键同步选中来源]                │
│  ☑ 课题组                │                                    │
│  ☐ 其他                  │ 1. QQ 导出    ✓                  │
│                          │ 2. 微信导出  ✓                  │
│ [微信] 示例账号            │ 3. 抽取      2 条                │
│  ☑ 示例账号(自聊)          │ 4. 预览 → 写入 → 清理            │
│  ☐ 家庭群                │                                    │
│                          │ 候选：                            │
│ [+ 添加会话]             │  ☑ 高数期末考 11-22 14:00        │
│                          │  ☑ 吃饭 11-22 18:00 二食堂       │
│                          │ [写入日历] [取消]                 │
│                          │ ☑ 完成后清理原始导出/截图/temp   │
└──────────────────────────┴────────────────────────────────────┘
```

### 交互规则

1. **单页**：会话/运行/候选都在同一页面；外部工具只做首次登录。
2. **保存订阅**：`sources.qq.chats[]`、`sources.wechat.chats[]` 持久化；下次自动带出。
3. **一键**：按来源顺序执行；单来源失败不阻塞另一个；最后汇总。
4. **预览必须确认**：候选默认勾选，但写入需要点击；不自动提交。
5. **清理默认开启**：显示删除文件数/释放 MB；允许用户取消。
6. **状态明确**：
   - sidecar 未启动
   - 账号未登录
   - 版本不支持
   - 导出任务失败
   - 清理失败
   
   错误要显示可操作建议，不显示空结果。
7. **不自动扫码/登录**。
8. **保留手动兜底**：导入 JSON/TXT/粘贴。

### 空/错误状态

| 状态 | UI 文案 | 动作 |
|---|---|---|
| QCE 未启动 | “QCE 未启动，请先运行 QCE 并扫码登录小号” | 复制启动路径/打开说明 |
| QCE 独立模式 | “当前是 standalone 模式，不能导出新记录” | 切换完整模式 |
| 微信未登录 | “请先登录小版本微信 4.1.12+ 小号” | 说明版本要求 |
| 微信 4.0.x | “wechat-chat-export 不支持 4.0.x” | 剪贴板/低版本适配器（未实现时禁用） |
| 无候选 | “选中时间范围内没有明确安排” | 扩大范围/手动导入 |
| 清理失败 | “原始导出未完全删除” | 显示路径/重试 |

---

## 5. 一键运行状态机

```text
idle
  → checking_source(qq)
  → checking_source(wechat)
  → exporting_qq
  → exporting_wechat
  → normalizing
  → extracting
  → preview_ready
  → committing (user)
  → cleaning
  → done / partial_failure
```

规则：

- `checking_source` 失败：跳过该来源并记录；继续另一个来源。
- 两个来源都失败：`failed`，不进入抽取。
- 导出成功但无消息：记录 `empty`，不算致命。
- 抽取失败：保留原始导出，**不清理**；让用户重试。
- 写入成功后再清理；写入失败不清理（便于重试）。
- 清理失败：`partial_success`，保留路径和错误，允许再次清理。

### 并发/锁

- 同一时间只允许一个 `run`。
- QCE 导出任务串行；微信 CLI 串行。
- 运行期间禁用“一键同步”按钮，显示取消。
- 进程退出/重启时，残留 run 标记为 `interrupted`；清理可手动执行。

---

## 6. 数据生命周期

```text
原始导出
  outputs/chat-exports/{qq,wechat}/<run>/
      ↓ 只读、解析
内存 Message[]
      ↓ 抽取
候选 Event[]（仅在 UI/响应中）
      ↓ 用户确认
timetable_store（日历 JSON）
      ↓ 成功后清理
删除原始导出 + 截图 + temp
```

- 不把原始消息写入日历 DB。
- 不把候选持久化到 outputs（除非用户显式导出 JSON）。
- 日志只记录文件名/数量/错误，不记录正文。
- 清理后 `outputs/chat-exports` 可以为空目录。

---

## 7. 选项与默认值

| 选项 | 默认 | 说明 |
|---|---|---|
| 时间范围 | 最近 7 天 | 支持自定义 |
| 抽取顺序 | 在线 → 本地 Ollama → 规则 | 失败自动降级 |
| 自动写日历 | **关** | 一键只到预览 |
| 导出媒体 | **关** | 只文本；图片/视频先不拉 |
| 清理原始导出 | **开** | 写入成功后 |
| 清理截图 | **开** | 白名单 |
| 清理 temp | **开** | `wechat-chat-export-sensitive` + 旧版 |
| 定时执行 | 暂不做 | 先手动一键；计划任务后续 |
| 自动登录 | **永不** | 用户扫码 |

---

## 8. 部署形态

- Windows 10/11 x64
- 本地端口：控制服务建议 `127.0.0.1:40700`，不监听 `0.0.0.0`
- QCE：`127.0.0.1:40653`
- 微信导出器：子进程，无固定端口
- 不注册开机自启；不加系统服务
- 退出控制服务时，不强制杀用户 QQ/微信；只结束自己启动的 sidecar（可选）

### 启动前检查

1. QCE 进程/端口/令牌
2. 微信版本（注册表/文件版本）
3. 微信进程（登录）
4. 导出目录可写
5. 旧日历 API 可用（若采用集成方式）
6. 清理白名单目录存在

---

## 9. 与旧项目的关系

旧项目 `digital_human_chatbot` 提供：

- `chat_import.py` 解析 QCE/微信 JSON
- `chat_extract.py` 在线/本地/规则抽取
- `chat_cleanup.py` 白名单清理
- `timetable_store.py` 日历/冲突/重复
- `/api/chat/*`、`/api/timetable/*`
- `webui/chat-extract.html` 现有单文件 MVP

新项目可以：

**方案 A（推荐 MVP）**：新工具调用旧项目 HTTP API（`/api/chat/extract`、`/api/chat/commit`），复用日历和清理；新项目只做采集/编排/单页。  
**方案 B（完全独立）**：复制旧项目自有模块到 `src/pipeline/`，不依赖旧项目进程；工作量大，需同步修复。

无论哪种，第三方 sidecar 都必须独立。

