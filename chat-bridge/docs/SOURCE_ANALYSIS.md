# 源码分析：QCE / wechat-chat-export

> 目的：给新项目 `chat-bridge` 的实现者一份**基于源码/真实输出**的接口说明。  
> 源码只读快照位于 `vendor/`，不要直接修改第三方源码；需要补丁时放 `patches/` 并附原因。
>
> 所有账号、token、聊天内容都不得写进文档、配置、日志或 Git。

---

## 1. QQ Chat Exporter（QCE）

### 1.1 版本与许可证

| 项 | 值 |
|---|---|
| 上游 | https://github.com/shuakami/qq-chat-exporter |
| 快照 | `vendor/qce-src/qq-chat-exporter-6.4.3/` |
| 版本 | v6.4.3 |
| 许可证 | **GNU GPL-3.0** |
| 本机运行包 | `<QCE安装目录>` |
| 运行方式 | QCE WebUI + NapCat/QQ 登录 |
| WebUI | `http://127.0.0.1:40653/qce` |
| 必需 | Windows QQNT 34606+（推荐 9.9.19-34740；本机实测 9.9.23-42430） |

**分发注意**：QCE 是 GPL-3.0。新工具应把 QCE 当独立进程/sidecar；如分发 QCE 二进制或修改版，必须履行 GPL（提供对应源码/许可证）。不要把 QCE 代码复制进闭源主程序。

### 1.2 源码结构

```text
qq-chat-exporter-6.4.3/
├─ qq-chat-export-core/      # Rust 导出/解析核心
├─ qq-chat-export-server/    # 本地 HTTP 服务
├─ qce-v4-tool/              # React/Next WebUI，前端调用 /api/*
├─ plugins/qq-chat-exporter/ # NapCat/QQ 插件
├─ installer/                # 安装器
├─ qce-viewer/               # 已导出文件查看器
├─ docs/                     # 使用手册
└─ README.md
```

关键参考文件：

```text
qce-v4-tool/hooks/use-api.ts
qce-v4-tool/lib/auth.ts
qce-v4-tool/lib/export-request.ts
qce-v4-tool/types/api.ts
qce-v4-tool/hooks/use-export-tasks.ts
```

### 1.3 鉴权

前端通过本地存储拿 QCE `accessToken`，请求加：

```http
Authorization: Bearer <accessToken>
X-Access-Token: <accessToken>
```

也支持 `?token=<accessToken>` 查询参数（下载/预览场景）。

Token 来源：

```text
%USERPROFILE%\.qq-chat-exporter\security.json
```

注意：该文件也包含 `secretKey`、IP 白名单等，**不要读入配置或日志**，只读取 `accessToken` 并在单次运行内存中使用。

> QCE WebUI 的 `/qce` 是页面路径；API 在 `/api/*`。适配器不要硬编码猜测，启动后先请求 `/api/system/info` 探测。

### 1.4 关键 API

#### 系统状态

```http
GET /api/system/info
```

关注字段：

```json
{
  "mode": "plugin|standalone",
  "napcat": {"online": true, "version": "..."},
  "name": "账号名",
  "version": "..."
}
```

`mode=standalone` 时不能列好友/群，也不能导出新记录。

#### 会话列表

```http
GET /api/groups?page=1&limit=1000
GET /api/friends?page=1&limit=1000
GET /api/recent-contacts?limit=500&includeAll=true
```

类型（来自 `qce-v4-tool/types/api.ts`）：

```ts
Group  { groupCode, groupName, memberCount, remark?, avatarUrl? }
Friend { uid, uin, nick, remark?, chatType? }
RecentContact { chatType, peerUid, peerUin?, name, classification }
```

映射到新项目的统一会话：

```text
群聊: {id: groupCode, name: groupName, type: "group", chatType: 2, peerUid: groupCode, peerUin: groupCode}
好友: {id: uid||uin, name: remark||nick, type: "private", chatType: 1, peerUid: uid, peerUin: uin}
特殊会话: 用 recent-contacts 的 chatType/peerUid；默认不在 MVP 导出范围
```

#### 创建导出任务

```http
POST /api/messages/export
```

请求（`qce-v4-tool/lib/export-request.ts` 的实际构造）：

```json
{
  "peer": {
    "chatType": 1,
    "peerUid": "u_xxx",
    "peerUin": "123456",
    "guildId": ""
  },
  "sessionName": "张三",
  "format": "JSON",
  "filter": {
    "startTime": 1795000000,
    "endTime": 1795600000,
    "includeRecalled": false
  },
  "options": {
    "batchSize": 5000,
    "includeResourceLinks": false,
    "includeSystemMessages": true,
    "filterPureImageMessages": false,
    "prettyFormat": true,
    "exportAsZip": false,
    "embedAvatarsAsBase64": false,
    "embedResourcesAsDataUri": false,
    "preferGroupMemberName": true,
    "debugExport": false,
    "outputDir": "C:\\...\\outputs\\chat-exports\\qq\\<run>"
  }
}
```

注意：

- `startTime/endTime` 是 **Unix 秒**
- `format` 用 `JSON`；不要用 streaming 模式（MVP）
- `outputDir` 建议由新工具指定到白名单目录
- 不需要媒体时关闭 resource links；已实测快速导出可跳过媒体
- `sessionName` 必填

响应（`APIResponse`）：

```json
{"success": true, "data": {"taskId": "...", "status": "running"}}
```

#### 轮询任务

```http
GET /api/tasks/<taskId>
```

`ExportTask` 关注字段：

```text
id, status(queued|pending|running|completed|failed|cancelled),
progress, messageCount, progressMessage, error,
peer, sessionName, startTime, endTime,
filePath/ fileName/ downloadUrl
```

完成条件：

```text
status == "completed" 且 filePath 存在（或 fileName 可定位）
status == "failed"/"cancelled" → 失败，读取 error
```

另有 `GET /api/tasks` 可列全部任务；MVP 用单任务轮询即可。

### 1.5 真实输出

QCE JSON 顶层（旧版本/当前 v6.4.3 实测）：

```json
{
  "metadata": {"name": "QQChatExporter", "version": "0.1.0"},
  "chatInfo": {
    "name": "示例好友",
    "type": "private",
    "selfUid": "...",
    "selfUin": "...",
    "peerUid": "...",
    "peerUin": "..."
  },
  "statistics": {},
  "messages": [
    {
      "sender": {"uid": "...", "uin": "...", "name": "示例账号"},
      "timestamp": 1795244946000,
      "time": "2026-11-21T07:09:06.000Z",
      "content": {"text": "..."},
      "type": "text"
    }
  ]
}
```

现有 `modules/chat_import.py`（旧项目）已适配：

- `chatInfo.name/type`
- `messages[].sender`（对象）
- `content.text` / `content.elements`
- 秒/毫秒 `timestamp`
- `selfUin` 判断“我”

新项目可以复制/参考这部分逻辑，但**不要把账号数据写进 fixture**；用脱敏样例。

### 1.6 QCE 集成建议

```text
chat-bridge 启动/检查
  → GET /api/system/info
  → 若未启动：提示用户启动 QCE（不自动登录）
  → 列会话
  → POST /api/messages/export
  → 轮询 /api/tasks/:id
  → 读取 filePath
  → 只读 JSON（不要同时读 TXT/MD）
  → 交给 chat_import/LLM
  → 完成后清理输出目录
```

**不要**用坐标点击 QCE GUI 作为主路径；坐标只做最后的兜底。

---

## 2. wechat-chat-export

### 2.1 版本与许可证

| 项 | 值 |
|---|---|
| 上游 | https://github.com/zhuzhangxue/wechat-chat-export |
| 快照 | `vendor/wechat-src/wechat-chat-export-1.4.0/` |
| 版本 | v1.4.0 |
| 许可证 | **Apache-2.0** |
| 本机运行包 | `<微信导出器目录>\WeChat-Chat-Export-for-LLM.exe` |
| 微信版本 | 4.1.12+；本机实测 4.2.0.53 |
| 底层 | `wechatauto-replica==1.2.4.4`，读取本机微信 DB |

**注意**：源码包包含 GUI、CLI 和 exporter_core；本机下载的 EXE **只有 GUI，没有独立 CLI**。一键自动化建议使用源码 `cli.py`（需要单独安装依赖），不要假设 EXE 支持命令行。

### 2.2 源码结构

```text
wechat-chat-export-1.4.0/
├─ app.py              # GUI
├─ cli.py              # CLI（新工具优先走这里）
├─ exporter_core.py    # 数据库读取/导出核心
├─ wechat_data_dirs.py # 数据目录探测
├─ preview.py          # 预览
├─ requirements.txt
├─ tests/
└─ README.md
```

`requirements.txt`（以快照为准）：

```text
zstandard
Pillow
psutil
imageio-ffmpeg
sherpa-onnx==1.13.6
soundfile>=0.12,<1
wechatauto-replica==1.2.4.4
```

### 2.3 CLI 参数（源码 `cli.py`）

```powershell
python cli.py "好友备注名或群名" --out <目录>
python cli.py --all --out <目录> --limit 20
python cli.py --clear-sensitive-cache
```

常用：

```text
--out <dir>
--images / --files / --voices / --videos / --media
--transcribe-voices
--all
--limit N
--db-dir <微信数据目录>
--clear-sensitive-cache
```

MVP 只用文本：

```powershell
python cli.py "<会话名>" --out "C:\...\outputs\chat-exports\wechat\<run>"
```

不要加媒体开关。

### 2.4 输出格式

每个会话目录：

```text
exports/
└─ 会话名/
   ├─ chat_full_for_llm.txt
   ├─ chat_full_for_llm.md
   └─ chat_full_parsed.json
```

**必须只读 JSON**；同目录 TXT/MD 会造成重复导入。旧项目 `tools/chat_mvp.py` 已按“目录优先 JSON”处理。

JSON 字段（真实 1.4.0 输出）：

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
      "content": "...",
      "type": "文本"
    }
  ]
}
```

现有适配支持：`chat_name/chat_type/messages[].sender/is_self/time/content`。

### 2.5 临时目录与清理

导出器正常退出会自动清理：

```text
%TEMP%\wechat-chat-export-sensitive\run-*
```

旧版/上游可能残留：

```text
%TEMP%\wechatauto_db\...
%TEMP%\wechatauto_keys\...
```

清理方式：

```powershell
python cli.py --clear-sensitive-cache
```

或在统一清理模块中按白名单删除（`modules/chat_cleanup.py` 已有实现）。

**不得删除**微信原始数据目录：

```text
Documents\Tencent Files\...
Documents\xwechat_files\...
```

### 2.6 版本兼容

| 微信版本 | 结果 |
|---|---|
| < 4.1.12（如 4.0.5.27） | **不支持** wechat-chat-export |
| 4.1.12+ | 支持；上游验证到 4.1.15.13 |
| 4.2.0.53 | 本机实测成功（JSON/文本） |

低版本不能只改 UI 样式解决；需要单独低版本适配器，或使用剪贴板/手动导出安全模式。新项目必须在界面上明确区分。

---

## 3. 两套源码能否“直接合并”

**不建议。**

| 维度 | QCE | 微信导出器 |
|---|---|---|
| 语言/栈 | Rust 服务端 + React + Node/NapCat | Python |
| 运行形态 | 独立 QQ/NapCat 进程 + HTTP | 独立进程/CLI |
| 许可证 | GPL-3.0 | Apache-2.0 |
| 账号风险 | 高（NapCat 登录） | 高（DB 解密） |
| 版本敏感 | QQNT/NapCat | 微信 DB/schema |
| 升级方式 | 上游发布/重建 | 上游发布/依赖 |

如果直接复制 QCE 代码进新项目：

- 需要 GPL-3.0 合规
- 需要维护 Rust/Node/NapCat 构建
- 需要处理 QQNT 注入/版本升级
- 账号/调试边界更危险

**结论：用 sidecar/子进程 + 本地 API/CLI，把风险隔离在独立进程。**

---

## 4. 真实测试记录（脱敏）

- QCE 小号（仅 2 好友、0 群）导出 1 条消息：
  - `明天...早7...集合` → MVP 抽出 11-22 07:00 早餐
- 微信 4.2.0.53 小号自聊 3 条消息：
  - `明天下午高数期末考，下午两点开始，之后六点在学校二食堂吃饭`
  - MVP 抽出：高数期末考 14:00；吃饭 18:00/二食堂
- 导出后原始文件/候选/截图/临时目录已清理
- 日历测试数据已删除（`events.json` 为空）

这些只用于验证格式；**不要把真实账号消息写进 fixtures**。fixtures 用合成数据。

