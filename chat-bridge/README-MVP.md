# chat-bridge MVP

本地单页工具：**QQ / 微信聊天 → 待办候选 → 确认后写入日历**。

当前是 MVP，重点是让你先看到完整交互效果：

- 默认 **演示模式**：不需要登录、不需要 QQ/微信数据，点「一键同步」就能看到候选、冲突提示、写入日历、清理结果。
- 真实来源状态检测：QQNT / 微信版本、进程、目录都会显示。
- QQ 可读取 `QQNT_CHLExport` 的导出目录（`c2c/*.json`、`group/*.json`）。
- 微信提供进程内 `exporter_core` 适配器；依赖未安装时会明确提示。
- QQNT 本地库自动解密（`qq_dump_db`）在 M1 接入，MVP 不假装成功。

## 快速开始

```powershell
# 在 chat-bridge 根目录
python -m src.server
```

或者双击：

```text
scripts\run.bat
```

启动后打开 <http://127.0.0.1:40700>。

第一次启动会在根目录生成 `config.json`，在 `outputs/` 下生成日历数据。

## 演示流程

1. 保持顶部「演示模式」开启；
2. 左侧勾选 QQ「项目群 + 班长」、微信「小行星」；
3. 点「一键同步」；
4. 看到 5 条候选，其中两条同一时间会标冲突；
5. 点「写入日历」；
6. 左侧「即将到来」出现事件；再同步一次并写入，会提示重复并跳过。

## 设置页

点右上角「设置」，进入功能分块磁贴（果冻点击效果）：

- **来源与演示**：演示模式、QQ 导出目录、微信源码目录；
- **本地模型**：Ollama 地址与模型，底部显示当前可用模型；
- **在线 API**：OpenAI 兼容 Base URL / 模型 / API Key，Key 只显示掩码；
- **数据与清理**：清理开关、联网补图开关、配置文件/密钥文件/数据目录路径。

每个二级页有独立保存按钮，点「← 设置」返回磁贴首页。

## 抽取方式与大模型

| 选项 | 行为 |
|---|---|
| 自动（推荐） | 本地 Ollama → 在线 API → 规则 |
| 本地模型 | 只走 Ollama；失败降级到规则，不会偷偷用 API |
| API 模型 | 只走在线 API；失败降级到规则，不会偷偷用本地 |
| 规则 | 只跑日期/动作规则，离线、快 |

- 本地默认 `http://127.0.0.1:11434` + `qwen2.5:7b`；
- 在线 API 走 OpenAI 兼容 `/chat/completions`，默认 `https://api.deepseek.com` + `deepseek-chat`；
- API Key 用 **Windows DPAPI** 加密保存到 `secrets.json`（gitignore），`config.json` 不保存 Key，接口只返回 `sk-****1234` 这种掩码；
- 同步完成后，阶段进度和统计会显示本次实际使用的抽取方式（如 `ollama:qwen2.5:7b` 或 `api:deepseek-chat`）。

## 真实来源

### QQ

默认走 **QQNT 本地库模式**，不经 QCE / NapCat 注入：

1. 登录你的测试小号，保持 QQ 运行；
2. 打开「设置 → 来源与演示」，确认 QQ 测试小号；`nt_db` 留空会自动探测
   `Documents\Tencent Files\<QQ号>\nt_qq\nt_db`；
3. 关闭「演示模式」；
4. QQ 卡片点「刷新会话」——首次会调用
   `qq_dump_db.exe` 解密、修复、列会话，约几十秒；
5. 勾选会话 → 一键同步；消息按时间范围读取，图片从 `nt_data/Pic` 按原图/压缩/缩略图优先级复制。

运行时依赖：

```text
vendor/qqnt-chl/       # QQNT_CHLExport v1.4.0 源码快照（MIT）
vendor/pydeps/         # protobuf 6.31.1（与上游 element_pb2 匹配）
scripts/qqnt_worker.py # 解密 → 修复 → 查询 → 图片 → 统一 JSON
```

worker 用 Python 3.11+；在「设置 → 来源与演示 → worker Python」里指定解释器（或配置 `sources.qq.python`）。
`qq_dump_db.exe` 只读 QQ 进程内存取密钥，不注入、不修改 QQ；明文临时库在
`outputs/chat-exports/.../.qqnt-work-*`，worker `finally` 删除。

如果报 `QQ_LOGIN_STALE` / `No keys recovered`，说明该测试号没有登录或数据库最近没有写入，先登录再刷新。

### 手动导出兜底（当前环境建议）

如果 app 内 worker 在 `qq_dump_db` 阶段卡住，可在**普通 CMD 窗口**手动导出，app 会自动优先读取：

```powershell
# 1) 先列会话，拿到聊天 ID（例如 qq:c2c:<uid>）
python scripts\qqnt_worker.py --mode list --qq <QQ号> --db-dir "%USERPROFILE%\Documents\Tencent Files\<QQ号>\nt_qq\nt_db" --vendor vendor\qqnt-chl --out outputs\qqnt-list.json

# 2) 写 chats.json（数组，元素是上一步的 id）
# 3) 导出 JSON + 图片
python scripts\qqnt_worker.py --mode export --qq <QQ号> --db-dir "%USERPROFILE%\Documents\Tencent Files\<QQ号>\nt_qq\nt_db" --vendor vendor\qqnt-chl --out outputs\chat-exports\qqnt-manual\qqnt.json --since 2026-10-31 --until 2026-11-29 --chats-file outputs\chat-exports\qqnt-manual\chats.json --media-out outputs\chat-exports\qqnt-manual\media --pic-source "%USERPROFILE%\Documents\Tencent Files\<QQ号>\nt_qq\nt_data\Pic"
```

导出成功后，app 的 QQ 来源会检测到 `outputs/chat-exports/qqnt-manual/qqnt.json` 并直接读取；写入日历后的清理会删除这个目录。

旧的「QQ 导出目录」仍保留为兜底：在设置里填 `QQNT_CHLExport` 的 `c2c/`、`group/` 输出目录即可。

### 微信

- 需要本机微信 4.1.12+ 已登录并后台运行；
- 上游源码在 `vendor/wechat-src/wechat-chat-export-1.4.0`；
- 依赖需要单独安装（参考上游 `requirements.txt`），未安装时状态会显示 `WECHAT_DEPS_MISSING`；
- 默认读取本地图片缓存，不联网补图。

## 数据与清理

```text
config.json              # 配置（不含 token/key）
outputs/timetable/       # 日历
outputs/chat-exports/    # 导出临时目录（白名单清理）
```

清理只允许 `outputs/chat-exports`、`outputs/chat-screenshots`、微信临时缓存；
不会删除微信原始库、项目源码、日历或配置。

## 测试

```powershell
python -m unittest discover -s tests -v
```

覆盖：演示全链路、日历去重、清理白名单/保护路径、QQ 导出目录解析、QQNT adapter mock、本地/API 降级顺序、DPAPI Key 存取。

## 已知限制（MVP）

- QQNT 本地库真实解密已接入；在普通窗口下可成功列出会话。app 内自动 worker 在部分环境会卡在 `qq_dump_db`，可用上面的“手动导出兜底”。
- 微信真实导出未在本机验证（依赖未安装）；
- 图片只读本地缓存，缺图会显示覆盖率，不联网下载；
- QQNT 多分片 `nt_msg.db` 暂按单库处理，后续按需扩展；
- 未做多用户/权限，只绑定 127.0.0.1。
