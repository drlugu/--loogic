# 交接文档：聊天记录一键拉取 → 待办 → 日历

> 交接日期：2026-11-21  
> 项目：`<旧项目根目录>`  
> 目标：把现有“聊天 → 待办”安全 MVP 升级成 **单页、一键、自动化** 的 QQ/微信聊天拉取与日历写入流程。  
> 说明：这是一份**独立项目的交接文档**，当前仓库只保留可复用的 MVP；新项目由其他子智能体实现，不要直接在旧代码上大改。

---

## 1. 一句话目标

用户预先选好 QQ/微信的小号、群聊/私聊、时间范围和日历；之后在**一个页面**点一次「一键同步」，系统完成：

```text
拉取聊天记录 → 统一消息格式 → 抽取待办 → 冲突/去重预览 → 写入日历 → 自动清理原始导出与临时文件
```

**登录/扫码仍必须由用户完成**。一键不等于替用户登录账号。

---

## 2. 当前已经有的东西（不要重复造）

### 2.1 安全 MVP（可复用）

| 文件 | 作用 |
|---|---|
| `modules/chat_import.py` | 解析粘贴文本、JSON、TXT、CSV；兼容 QCE 和微信导出 JSON |
| `modules/chat_extract.py` | 在线模型 → 本地 Ollama(qwen2.5:7b) → 日期规则；规则校准模型日期 |
| `modules/chat_cleanup.py` | 白名单清理原始导出、截图、`%TEMP%` 微信临时库 |
| `modules/timetable_store.py` | 日历事件存储、冲突、重复、提醒、导入 |
| `modules/avatar_server.py` | 现有 HTTP API 入口 |
| `webui/chat-extract.html/.css/.js` | 现有“聊天 → 待办”页面（单文件导入 + 剪贴板 + 候选确认） |
| `webui/timetable.html/.css/.js` | 日历页面 |
| `tools/chat_mvp.py` | 命令行 MVP：目录/文件 → 候选 → JSON |
| `tests/selftest_chat_extract.py` | 22 项，聊天解析/规则/模型校准 |
| `tests/selftest_chat_cleanup.py` | 5 项，清理白名单/保护路径 |
| `tests/selftest_timetable.py` | 23 项，日历/冲突/重复/导入 |
| `tests/selftest_web_page.py` | 32 项，页面加载 |

现有 API：

```text
GET  /api/chat/status
POST /api/chat/parse
POST /api/chat/extract
POST /api/chat/commit
POST /api/chat/cleanup
GET/POST /api/timetable*
```

现有 CLI：

```powershell
python tools/chat_mvp.py --qq <QCE导出> --wechat <微信导出> --rules
python tools/chat_mvp.py --qq <QCE导出> --wechat <微信导出> --json-out out.json
```

### 2.2 已实现清理功能（必须保留）

`POST /api/chat/cleanup` 已接进 `webui/chat-extract.html`：

- 「写入后删除原始导出/截图」
- 「清理微信导出临时数据库/密钥缓存」
- 默认目录：`outputs/chat-exports`
- 只允许：
  - `outputs/chat-exports`
  - `outputs/chat-screenshots`
  - `%TEMP%\wechat-chat-export-sensitive`
  - `%TEMP%\wechatauto_db`
  - `%TEMP%\wechatauto_keys`
  - `Downloads` 下 `qce-/wechat-/chat-` 前缀截图
- 拒绝：微信原始数据库、项目源码/日历/配置、任意其他目录
- 绝不删除微信原始聊天库

**新项目必须沿用这套白名单，不允许改成任意路径删除。**

### 2.3 真实工具/格式资产

#### QQ QCE

- 外部工具：`shuakami/qq-chat-exporter`（QCE）v6.4.3
- 本机位置：`<QCE安装目录>`
- 启动：`launcher-user.bat "<QQNT安装目录>\QQ.exe"`，WebUI：`http://127.0.0.1:40653/qce`
- 依赖 NapCat 扫码登录；**不要打包进本项目**，不要自动登录
- QCE JSON 结构：

```json
{
  "chatInfo": {"name": "群名", "type": "private|group"},
  "selfUin": "10001",
  "messages": [
    {
      "sender": {"uin": "10002", "name": "张三"},
      "timestamp": 1795244946000,
      "content": {"text": "明天下午三点开会"}
    }
  ]
}
```

已适配：`chatInfo.name/type`、`messages[].sender`、`content.text`、毫秒/秒 timestamp、`selfUin`。

#### 微信

- 外部工具：`zhuzhangxue/wechat-chat-export` v1.4.0
- 本机位置：`<微信导出器目录>\WeChat-Chat-Export-for-LLM.exe`
- 微信版本：**4.2.0.53**（满足 4.1.12+；4.0.x 不满足）
- 依赖 `wechatauto-replica==1.2.4.4`，读取本机微信数据库；高风险、版本敏感
- 当前包只有 GUI EXE，没有独立 CLI；一键自动化建议从源码运行 `cli.py` 或做 GUI 自动化，**不要假装 EXE 有 CLI**
- 导出目录结构：

```text
exports/
└─ 会话名/
   ├─ chat_full_for_llm.txt
   ├─ chat_full_for_llm.md
   └─ chat_full_parsed.json
```

**重要**：同一目录同时有 TXT/MD/JSON 时，只能导入 JSON，否则会重复三份。`tools/chat_mvp.py` 已修成“目录优先 JSON”；新项目的 UI 也要按此规则。

微信 JSON 结构：

```json
{
  "exporter_version": "1.4.0",
  "chat_type": "private",
  "chat_name": "示例账号",
  "messages": [
    {
      "sender": "我",
      "is_self": true,
      "time": "2026-11-21 16:01:03",
      "content": "明天下午有高数期末考，下午两点开始，之后六点在学校二食堂吃饭"
    }
  ]
}
```

已适配：`chat_name`、`chat_type`、`messages[].sender`、`is_self`、`time`、`content`。

微信临时目录：

```text
%TEMP%\wechat-chat-export-sensitive\run-*
%TEMP%\wechatauto_db\...
%TEMP%\wechatauto_keys\...
```

导出器正常退出会自动清 `run-*`；旧版 `wechatauto_db` 需显式清理。新项目应把清理做成必选项，并在导出器异常退出后也能清理。

---

## 3. 目标页面（单页 UX）

建议新页面：`/chat-sync.html`（独立项目也可以叫 `/sync.html`）。

```text
┌──────────────────────────────────────────────────────────┐
│ 聊天 → 待办     QQ: 已就绪 / 微信: 需登录      [设置]    │
├───────────────────────┬──────────────────────────────────┤
│ 来源与已选会话         │ 本次运行                         │
│                       │                                  │
│ QQ 小号 示例账号           │ 时间范围：[最近7天 ▾]            │
│  ☑ 项目群              │ [一键同步选中来源]               │
│  ☑ 课题组              │                                  │
│  ☐ 其他群              │ 进度：                          │
│                       │  1. 导出 QQ ... 完成            │
│ 微信 示例账号            │  2. 导出微信 ... 完成            │
│  ☑ 示例账号(自聊)        │  3. 抽取 ... 2 条                │
│  ☐ 家庭群              │  4. 预览 → 写入 → 清理           │
│                       │                                  │
│ [+ 从来源添加会话]     │ 候选待办（可勾选/编辑）          │
│                       │ [写入日历] [取消]                │
└───────────────────────┴──────────────────────────────────┘
```

### 交互要求

1. **单页完成**：不要跳转多个工具页面；外部 QCE/微信 GUI 只用于首次登录/配置。
2. **保存订阅**：每个来源保存 `chat_id/name/type/enabled/last_sync`；下次打开自动带出。
3. **一键同步**：对勾选来源依次执行；单来源失败不阻塞另一来源，最后汇总。
4. **先预览后写入**：默认不自动写日历；候选必须用户确认。
5. **完成后自动清理**：默认勾选；显示删除文件数和释放空间。
6. **状态明确**：外部工具未启动/微信未登录/版本不支持时，显示具体原因与操作入口，不假装成功。
7. **不自动登录**：扫码/登录永远由用户完成。
8. **可手动导入**：保留“导入文件/粘贴”作为外部工具失败时的兜底。

---

## 4. 架构建议

```text
webui/chat-sync.html/.js/.css
        │
        ▼
modules/chat_sync.py                 ← 新：编排器（单页一键）
  ├─ modules/chat_sync_config.py     ← 新：来源/会话/时间范围配置
  ├─ modules/adapters/qq_qce.py      ← 新：QCE 会话列表 + 导出
  ├─ modules/adapters/wechat_export.py ← 新：微信 CLI/导出
  ├─ modules/chat_import.py          ← 复用：统一消息模型
  ├─ modules/chat_extract.py         ← 复用：LLM/规则抽取
  ├─ modules/chat_cleanup.py         ← 复用：白名单清理
  └─ modules/timetable_store.py      ← 复用：写日历/冲突
```

### 4.1 适配器接口（必须统一）

```python
class ChatAdapter:
    source: str          # "qq" | "wechat"

    def status(self) -> dict:
        """返回 {ready, version, logged_in, tool_running, reason}"""

    def list_chats(self) -> list[dict]:
        """返回 [{id,name,type,last_message_at}]"""

    def export(self, chat_ids: list[str], since: str, until: str,
               out_dir: str) -> dict:
        """导出到 out_dir，返回 {ok, files, errors}"""

    def cleanup(self, out_dir: str) -> dict:
        """调用统一清理，不自行删任意路径"""
```

### 4.2 配置数据模型

建议 `outputs/chat_sync.json`（不要存账号密码/令牌）：

```json
{
  "version": 1,
  "sources": {
    "qq": {
      "enabled": true,
      "adapter": "qce",
      "display_name": "QQ 小号",
      "chats": [
        {"id": "group_123", "name": "项目群", "type": "group", "enabled": true}
      ]
    },
    "wechat": {
      "enabled": true,
      "adapter": "wechat_chat_export",
      "display_name": "微信小号",
      "chats": [
        {"id": "wxid_xxx", "name": "示例账号", "type": "private", "enabled": true}
      ]
    }
  },
  "extract": {"since_days": 7, "llm": "auto", "auto_commit": false},
  "cleanup": {"raw": true, "temp": true, "screenshots": true}
}
```

不要把 QCE token、微信 key、DB 路径写进配置或仓库。

### 4.3 新 API 草案

```text
GET  /api/chat-sync/status
GET  /api/chat-sync/config
PUT  /api/chat-sync/config
GET  /api/chat-sync/chats?source=qq
POST /api/chat-sync/run                 # {sources,chat_ids,since,until,extract}
GET  /api/chat-sync/run/<run_id>        # 进度/阶段/错误
POST /api/chat-sync/commit              # 复用 /api/chat/commit
POST /api/chat-sync/cleanup             # 复用 /api/chat/cleanup
```

`run` 返回阶段：

```json
{
  "run_id": "...",
  "stages": [
    {"name": "qq_export", "status": "done"},
    {"name": "wechat_export", "status": "done"},
    {"name": "extract", "status": "done"},
    {"name": "cleanup", "status": "pending"}
  ],
  "candidates": []
}
```

### 4.4 一键执行顺序

```text
1. 检查适配器 ready/登录/版本
2. 导出 QQ 选中会话 → outputs/chat-exports/qq/<run>/
3. 导出微信选中会话 → outputs/chat-exports/wechat/<run>/
4. chat_import 只读每个会话的 JSON（优先 JSON，忽略同级 TXT/MD）
5. chat_extract：在线 → 本地 Ollama → 规则
6. 候选去重/冲突检查
7. 前端预览、用户勾选/编辑
8. /api/chat/commit 写日历
9. /api/chat/cleanup 删除原始导出/截图/temp（失败重试一次）
10. 记录 last_sync，不保存原始聊天
```

**写日历必须由用户确认**；不要默认把模型结果直接写进去。

---

## 5. QQ 一键化：推荐路线

### 路线 A（推荐，可控）：QCE WebUI/API

QCE 本身已有会话列表、批量选择、导出任务。新项目需要：

1. 启动 QCE（用户已登录小号）
2. 读取 `%USERPROFILE%\.qq-chat-exporter\security.json` 的 `accessToken`（只在内存中使用，不写配置/日志）
3. 调用 QCE 本地 HTTP API：
   - 列会话
   - 创建导出任务（JSON、时间范围、快速导出/跳过媒体）
   - 轮询任务直到完成，读取输出路径
4. 把 QCE 输出的 JSON 交给 `chat_import`

> **待确认**：QCE 的 API 路径/参数没有在本仓库封装；子智能体需要先用浏览器 DevTools 抓取 QCE WebUI 的 `/api/*` 请求，写成最小客户端。不要猜接口。

### 路线 B（不推荐）：GUI 自动化

坐标点击 QCE 导出按钮、填目录、选会话。优点是不用 API；缺点是分辨率/DPI/窗口位置一变就失效，且已实测填字段容易填错。只作为兜底。

### 风险

- NapCat 是非官方 QQ，封号风险
- 只能用测试小号
- 不要自动登录/保存密码
- 导出只选需要的会话，禁止默认全量

---

## 6. 微信一键化：推荐路线

### 推荐：从 `wechat-chat-export` 源码跑 CLI

README 支持：

```powershell
python cli.py "好友备注名或群名" --all --limit 20
python cli.py --all --limit 20
python cli.py --clear-sensitive-cache
```

新项目应：

1. 检测微信版本 ≥ 4.1.12
2. 要求微信已登录并后台运行
3. 调用源码 `cli.py`（不要依赖 GUI 的鼠标操作）
4. 输出目录固定为 `outputs/chat-exports/wechat/<run>/`
5. 完成后调用 `--clear-sensitive-cache` 或统一清理模块

### 当前限制

- 本机安装包只有 GUI EXE，没有 CLI；需要从源码安装依赖，或由子智能体做 GUI 自动化
- 微信 4.0.x 不支持；不要用“换个皮肤”声称兼容
- 低版本方案只能是：
  - 另一套 4.0 读取器（需单独验证；高风险）
  - 剪贴板/手动导出安全模式
- 导出目录同时有 TXT/MD/JSON 时必须只读 JSON

### 风险

- 数据库解密、账号/隐私高风险
- 只用小号；不要处理主号
- 导出后立即删除原始 JSON/TXT/MD 和 temp
- 不要把聊天内容传给不需要的在线模型；在线前脱敏/明示

---

## 7. 低版本/高版本兼容策略

```text
微信 < 4.1.12（如 4.0.x）
  → 不支持 wechat-chat-export
  → 必须选：低版本适配器（另行验证）或剪贴板安全模式

微信 ≥ 4.1.12（当前 4.2.0.53 已实测）
  → wechat-chat-export 高版本适配器

QQ
  → QCE + NapCat（小号）
```

统一 UI 上显示：

```text
微信 4.2.0.53 · 高版本模式
微信 4.0.x · 低版本适配器/剪贴板
QQ 9.9.x · QCE
```

不要在没有低版本后端的情况下把低版本按钮做成可用。

---

## 8. 隐私/安全要求（硬性）

1. **不把外部工具打包进主项目**；用户自行下载、确认、运行。
2. **不自动登录**；扫码由用户完成。
3. **不保存 QCE token、微信 key、数据库路径**；只在单次运行内存中使用。
4. 原始聊天只放 `outputs/chat-exports/<run>/`；导入后自动删除。
5. 清理必须是白名单；拒绝微信原始库、项目源码/日历/配置、任意路径。
6. 在线 LLM 前提示“勾选会话内容会发送给在线模型”；默认本地 Ollama/规则。
7. 只处理本人/已授权数据；小号测试；遵守微信/QQ 服务条款。
8. 不把原始聊天、截图、token 写入日志或提交到 Git。

---

## 9. 子智能体拆工建议

共享目录：`<旧项目根目录>`（或新项目根目录）。  
要求：写范围互不重叠；主智能体负责最终集成/验收。

### 子任务 A：QCE 适配器

- 读取/启动 QCE、token、列会话、创建/轮询导出任务
- 输出 `modules/adapters/qq_qce.py`
- 只改 `modules/adapters/`、`tests/test_qq_qce.py`
- 先抓 QCE WebUI API，不要猜

### 子任务 B：微信适配器

- 源码 CLI 封装 / 版本检测 / 导出目录
- 输出 `modules/adapters/wechat_export.py`
- 处理 4.2.0.53；4.0.x 明确失败
- 只改 `modules/adapters/`、`tests/test_wechat_export.py`

### 子任务 C：编排/配置/API

- `chat_sync.py`、`chat_sync_config.py`
- `/api/chat-sync/*`
- 复用 `chat_import`/`chat_extract`/`chat_cleanup`
- 不要改 UI

### 子任务 D：单页 UI

- `webui/chat-sync.html/.js/.css`
- 来源卡片、会话勾选、进度、候选、清理开关
- 复用 `/api/chat-sync/*`，不改后端

### 子任务 E：测试/验收/清理

- fixtures、端到端模拟、清理白名单回归
- 不接触真实账号
- 验收前一键运行的完整日志

---

## 10. 验收标准

### 必测

- [ ] 预设 1 个 QQ 群 + 1 个微信群，一键运行 → 候选 → 写入日历
- [ ] 第二次运行不重复写入（去重/幂等）
- [ ] QQ 成功、微信失败时，不阻塞 QQ，并在 UI 显示失败原因
- [ ] 微信/QQ 未登录/工具未启动时，明确提示，不产生空结果
- [ ] 写入后 `outputs/chat-exports` 和微信 temp 被清理
- [ ] 清理拒绝微信原始库/源码/任意目录
- [ ] 低版本 4.0.x 不伪装成功，显示不支持
- [ ] 页面默认候选必须人工勾选/确认
- [ ] 不保存 token/key；日志无原始聊天
- [ ] 单页完成，不要求用户跳多个页面

### 非功能

- [ ] 空闲时无后台轮询/无常驻导出器
- [ ] 单次运行结束后进程/内存释放
- [ ] 失败/超时不会留下临时密钥/解密库
- [ ] 30 分钟无操作不会挂住 UI

---

## 11. 现有测试/fixtures

```powershell
python tests\selftest_chat_extract.py
python tests\selftest_chat_cleanup.py
python tests\selftest_timetable.py
python tests\selftest_web_page.py
python tools\chat_mvp.py --qq tests\fixtures\chat_mvp\qq-qce.json --wechat tests\fixtures\chat_mvp\wechat-export.json --rules
```

- `tests/fixtures/chat_mvp/qq-qce.json`：QCE 结构
- `tests/fixtures/chat_mvp/wechat-export.json`：微信结构
- 2026-11-21 实测：
  - QQ 小号真实 1 条消息 → 11-22 07:00 吃早餐 ✓
  - 微信 4.2.0.53 真实 3 条消息 → 高数期末考 14:00 + 吃饭 18:00 ✓
  - 清理 API/模块 ✓
  - 测试数据已清理，日历为空

---

## 12. 当前环境状态（交接时）

- 工作目录：`<旧项目根目录>`
- Node/Electron：已安装
- Python：`<Python解释器>`
- Ollama：`qwen2.5:7b` 可用（`http://127.0.0.1:11434`）
- 在线模型：已配置（DeepSeek）
- 日历数据：`outputs/timetable/events.json` 为空
- 测试后端：已停止
- QCE：已停止，账号数据已清理，程序目录保留
- 微信导出器：已停止，原始导出已清理，程序目录保留
- 微信：4.2.0.53，小号「示例账号」（测试用；不要当主号）
- QQ：9.9.x NT，QCE 小号「示例账号」已测试；账号数据已清理
- 没有 git commit；工作区有之前功能改动

---

## 13. 未决问题（开工前确认）

1. QCE 用 **HTTP API** 还是 GUI 自动化？（建议 API；需抓包）
2. 微信用 **源码 CLI** 还是 GUI 自动化？（建议 CLI；需安装源码依赖）
3. 一键运行默认是否自动提交候选？建议 **默认不自动提交**
4. 定时自动同步是否需要？建议先手动一键，再加计划任务
5. 低版本微信 4.0.x 是否投入单独读取器？高风险，建议先剪贴板兜底
6. 是否允许外部工具自动启动？建议不自动登录；可提示/启动但由用户扫码

---

## 14. 交接检查清单

- [ ] 新项目根目录/仓库已建
- [ ] 复制本文件到新项目 `docs/`
- [ ] 确认不直接修改旧项目的日历数据库
- [ ] 确认外部工具路径/版本/账号为测试小号
- [ ] 先做 QCE API/微信 CLI 的最小 spike
- [ ] 先跑 `tests/fixtures`，再接真实账号
- [ ] 清理白名单先写测试，再接真实导出
- [ ] 一键流程必须默认“预览后确认”
- [ ] 完成后删除原始导出、截图、临时库，并验证

---

## 15. 关键提醒

> **不要为了“一键”自动登录 QQ/微信，也不要把 token/key 写进配置或日志。**
>
> **不要把“统一 UI”误解成“统一读取引擎”。** QQ 用 QCE/NapCat，微信用 wechat-chat-export（或低版本适配器）；两者都可以输出统一 JSON，但底层风险/版本要求不同。
>
> **导出后必须清理。** 原始聊天、截图、临时解密数据库都属于敏感数据；清理功能不是可选项。

