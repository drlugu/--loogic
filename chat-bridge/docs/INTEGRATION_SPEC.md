# chat-bridge 集成规格

> 实现者按本文写代码；本文不包含实现。  
> 相关：`SOURCE_ANALYSIS.md`、`ARCHITECTURE.md`、`SUBAGENT_TASKS.md`。

---

## 1. 统一数据模型

### Conversation

```json
{
  "id": "qq:group:123456",
  "source": "qq",
  "adapter": "qce",
  "name": "项目群",
  "type": "group",
  "peer_uid": "u_xxx",
  "peer_uin": "123456",
  "chat_type": 2,
  "last_message_at": "2026-11-21T16:00:00"
}
```

### Message

```json
{
  "sender": "张三",
  "time": "2026-11-21 16:01:03",
  "text": "明天下午三点开会",
  "is_self": false,
  "source_message_id": "..."
}
```

### CandidateEvent

```json
{
  "title": "开会",
  "all_day": false,
  "start": "2026-11-22T15:00",
  "end": "2026-11-22T16:00",
  "date": "2026-11-22",
  "end_date": "2026-11-22",
  "location": "教学楼201",
  "participants": "项目群",
  "calendar": "我的日历",
  "notes": "",
  "source": "chat",
  "source_ref": "chat:hash",
  "confidence": 0.9,
  "source_quote": "原文",
  "conversation": "项目群"
}
```

字段必须与旧项目 `chat_extract`/`timetable_store` 兼容；不要自造日历 schema。

---

## 2. Adapter 接口

所有适配器实现：

```python
class ChatAdapter:
    source: str  # "qq" | "wechat"

    def status(self) -> dict:
        """
        {
          "ready": bool,
          "running": bool,
          "version": str,
          "logged_in": bool,
          "reason": str,
          "capabilities": {"text": true, "media": false, "history": true}
        }
        """

    def list_chats(self) -> list[dict]:
        """Conversation 子集：id/name/type/peer_uid/peer_uin/chat_type"""

    def export(self, chats: list[dict], since: str, until: str,
               out_dir: str, media: bool = False) -> dict:
        """
        {
          "ok": bool,
          "files": [str],
          "task_ids": [str],
          "errors": [{"chat": str, "error": str}]
        }
        """
```

要求：

- `export` **不自动登录**；`status.ready=false` 时直接返回可读错误。
- 只导出 `chats` 指定的会话；禁止默认全量。
- 导出文件写到给定 `out_dir`，不得写到用户桌面/微信数据目录。
- 失败不清理成功文件（保留供重试），由编排器决定。

---

## 3. QCE 适配器

### 3.1 探测

```text
BASE = http://127.0.0.1:40653
GET  /api/system/info
Headers: Authorization: Bearer <token>; X-Access-Token: <token>
```

启动时尝试定位 token：

```text
%USERPROFILE%\.qq-chat-exporter\security.json → accessToken
```

只在内存保存；不写日志/配置。

### 3.2 列表

并行/顺序拉：

```text
GET /api/groups?page=1&limit=1000
GET /api/friends?page=1&limit=1000
```

分页直到 `hasNext=false`（MVP 可只取前 1000，但要在 UI 标注）。

映射：

```text
group:  id="qq:group:"+groupCode, name=groupName, type="group", chat_type=2,
        peer_uid=groupCode, peer_uin=groupCode
friend: id="qq:private:"+(uid||uin), name=remark||nick, type="private", chat_type=1,
        peer_uid=uid, peer_uin=uin
```

特殊会话/服务号默认不导出；需要时从 `/api/recent-contacts` 明确加入。

### 3.3 导出

对每个选中会话：

```http
POST /api/messages/export
```

Body 见 `SOURCE_ANALYSIS.md` §1.4。要点：

- `format: "JSON"`
- `startTime`/`endTime` Unix 秒；`since/until` 是日期时按本地时区转当天 00:00/23:59
- `outputDir` = `<out_dir>/<safe_session_name>`
- `includeResourceLinks=false`，媒体关闭
- `embedAvatarsAsBase64=false`
- `exportAsZip=false`

响应取 `data.taskId`；轮询：

```text
GET /api/tasks/<taskId>
```

直到 `status=completed`，读取 `filePath`/`fileName`；失败返回 `error`。

### 3.4 错误映射

| QCE 情况 | 错误码 | UI |
|---|---|---|
| 连接失败 | `QCE_OFFLINE` | 启动 QCE |
| 401/403 | `QCE_AUTH` | 重新读取 token |
| `mode=standalone` | `QCE_STANDALONE` | 切完整模式 |
| 任务 failed | `QCE_EXPORT_FAILED` | 显示 error |
| 超时 | `QCE_TIMEOUT` | 重试/缩小范围 |

---

## 4. 微信适配器

### 4.1 探测

读取：

```text
注册表 DisplayVersion（可能过期）
D:\Weixin\Weixin.exe FileVersion（实际版本，优先）
```

要求 `>= 4.1.12`；否则：

```text
WECHAT_VERSION_UNSUPPORTED
```

不要用 UI “兼容模式”掩盖。

### 4.2 运行

源码模式（推荐）：

```powershell
<venv-python> cli.py "<chat_name>" --out "<out_dir>" [--db-dir "..."]
```

- `cwd = vendor/wechat-src/wechat-chat-export-1.4.0`
- `env` 继承；不要把 token/key 写入环境
- 超时：默认 600s/会话；`--all` 不建议在 MVP 用
- 解析 stdout 只用于日志；退出码 0 才算成功
- 成功后目录必须包含 `chat_full_parsed.json`

GUI 模式（兜底，不推荐）：外部 EXE 只有 GUI，不能当 CLI 调用。

### 4.3 输出规范化

只读：

```text
<out_dir>/<会话名>/chat_full_parsed.json
```

忽略同级 `.txt/.md`。解析字段见 `SOURCE_ANALYSIS.md` §2.4；复用旧项目 `chat_import`。

### 4.4 清理

优先让导出器自己清理：

```powershell
<venv-python> cli.py --clear-sensitive-cache
```

再由 `cleanup` 删除：

```text
outputs/chat-exports/wechat/<run>/
%TEMP%\wechat-chat-export-sensitive
%TEMP%\wechatauto_db
%TEMP%\wechatauto_keys
```

### 4.5 低版本

```text
< 4.1.12 → 不支持；UI 禁用自动导出
```

只允许：

- 低版本适配器（需另一套源码，单独任务，未实现）
- 剪贴板/手动导出

---

## 5. 配置

`config.json`（不存 token/key）：

```json
{
  "version": 1,
  "server": {"host": "127.0.0.1", "port": 40700},
  "calendar_api": "http://127.0.0.1:8000",
  "sources": {
    "qq": {
      "enabled": true,
      "adapter": "qce",
      "qce_base": "http://127.0.0.1:40653",
      "chats": [
        {"id": "qq:group:123", "name": "项目群", "type": "group", "enabled": true}
      ]
    },
    "wechat": {
      "enabled": true,
      "adapter": "wechat_chat_export",
      "source_dir": "vendor/wechat-src/wechat-chat-export-1.4.0",
      "python": "python",
      "chats": [
        {"id": "wxid_xxx", "name": "示例账号", "type": "private", "enabled": true}
      ]
    }
  },
  "run": {
    "since_days": 7,
    "media": false,
    "auto_commit": false,
    "extract_method": "auto"
  },
  "cleanup": {"raw": true, "screenshots": true, "temp": true}
}
```

- `qq` token 不存配置；从 `%USERPROFILE%` 读取。
- 微信 key/DB 不存配置；导出器自己处理。
- 配置文件可被用户编辑；启动时校验。

---

## 6. HTTP API

```text
GET  /api/status
GET  /api/config
PUT  /api/config
GET  /api/chats?source=qq|wechat
POST /api/run
GET  /api/run/<run_id>
POST /api/commit
POST /api/cleanup
GET  /api/runs
```

### POST /api/run

```json
{
  "sources": ["qq", "wechat"],
  "since": "2026-11-15",
  "until": "2026-11-21",
  "extract": true,
  "cleanup_after_commit": false
}
```

返回：

```json
{
  "run_id": "...",
  "status": "running",
  "stages": [
    {"name": "qq_export", "status": "pending"},
    {"name": "wechat_export", "status": "pending"},
    {"name": "normalize", "status": "pending"},
    {"name": "extract", "status": "pending"}
  ]
}
```

### GET /api/run/<id>

```json
{
  "id": "...",
  "status": "preview_ready|failed|partial|committed|cleaned",
  "stages": [],
  "candidates": [],
  "errors": [],
  "artifacts": {"qq_dir": "...", "wechat_dir": "..."}
}
```

### POST /api/commit

请求：

```json
{"run_id": "...", "events": [CandidateEvent]}
```

实现可以转发到旧项目：

```text
POST http://127.0.0.1:8000/api/chat/commit
```

或调用本地 `timetable_store.import_events`（若采用方案 B）。

### POST /api/cleanup

请求：

```json
{
  "paths": [".../outputs/chat-exports/qq/<run>", ".../wechat/<run>"],
  "include_temp": true,
  "include_screenshots": true
}
```

实现必须复用旧项目 `modules/chat_cleanup.py` 的白名单，不得自行 `shutil.rmtree(任意路径)`。

---

## 7. 编排流程（伪代码）

```python
def run(config, request):
    run_id = new_id()
    ensure_single_run()
    chats = selected(config, request.sources)

    for source in request.sources:
        adapter = get_adapter(source)
        st = adapter.status()
        if not st.ready:
            mark_skipped(source, st.reason)
            continue
        out = outputs/chat-exports/{source}/{run_id}
        res = adapter.export(chats[source], request.since, request.until, out)
        if not res.ok:
            errors.append(...)
            continue
        files[source] = res.files

    convs = normalize_only_json(files)  # 目录有 JSON 时忽略 TXT/MD
    if not convs:
        return failed("没有可抽取的对话")

    candidates = extract(convs, since, until)  # 在线→Ollama→规则
    return preview_ready(candidates, artifacts=dirs)
```

提交后：

```python
if commit_ok and config.cleanup.raw:
    cleanup(artifacts, include_temp=config.cleanup.temp)
```

---

## 8. 去重与幂等

- 同一会话、同一消息、同一事件不要重复写入。
- 候选 `source_ref` 稳定（会话 id + 消息 id/时间 + 标题）。
- 日历提交用 `timetable_store.import_events` 的去重/`source_ref`。
- 重复运行同一时间范围不应产生重复事件。
- 失败重试不重复 commit：commit 需要幂等/固定 `source_ref`。

---

## 9. 清理白名单（必须）

允许：

```text
outputs/chat-exports/**
outputs/chat-screenshots/**
%TEMP%\wechat-chat-export-sensitive\**
%TEMP%\wechatauto_db\**
%TEMP%\wechatauto_keys\**
Downloads/qce-*.png|jpg|jpeg|webp
Downloads/wechat-*.png|jpg|jpeg|webp
Downloads/chat-*.png|jpg|jpeg|webp
```

拒绝：

```text
微信原始数据目录
Documents\Tencent Files
Documents\xwechat_files
项目源码/日历/配置
任意用户目录
```

实现参考旧项目 `modules/chat_cleanup.py`（已测 5/5）。

---

## 10. 日志与隐私

- 日志只写：
  - run_id、来源、会话名/数量、文件数、错误类型
- 不写：
  - 消息正文、token、key、wxid/QQ 号、完整文件路径（可写相对路径）
- UI 不显示 token。
- 在线 LLM 前显示“选中会话内容会发给在线模型”。
- 默认本地 Ollama/规则。

---

## 11. 测试要求

### Adapter 单元

- QCE mock HTTP server：`system/info`、`groups`、`friends`、`messages/export`、`tasks/:id`
- 微信 CLI mock subprocess：成功/失败/超时/版本不支持
- 清理白名单：允许/拒绝/保护路径
- 规范化：QCE JSON、微信 JSON、目录 JSON 优先

### 端到端（不接真实账号）

- 用 fixtures 模拟 QCE/微信导出文件
- `/api/run` → candidates → `/api/commit` mock → cleanup
- 断言：
  - 候选字段兼容日历
  - 无原始文件残留
  - 单来源失败不阻塞另一个

### 真实测试（人工，小号）

- QQ 小号：1 群 + 1 好友
- 微信小号：1 私聊
- 只导出文本；跑完立即清理
- 不把真实数据加入仓库

---

## 12. 验收清单

- [ ] 单页可保存/恢复 QQ/微信会话配置
- [ ] 一键运行两来源；失败可解释
- [ ] 只读 JSON，不重复 TXT/MD
- [ ] 候选可编辑/勾选，默认不自动写
- [ ] 写日历成功后再清理
- [ ] 清理不碰微信原始库
- [ ] QCE token 不落配置/日志
- [ ] 微信 4.0.x 显示不支持
- [ ] 测试通过（见 §11）
- [ ] 许可证/NOTICE 齐全

