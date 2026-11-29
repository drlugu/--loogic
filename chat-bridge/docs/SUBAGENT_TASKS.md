# chat-bridge 子智能体任务拆分

> 所有实现者先读 `README.md`、`SOURCE_ANALYSIS.md`、`ARCHITECTURE.md`、`INTEGRATION_SPEC.md`。  
> 工作目录：`chat-bridge（仓库根目录）`  
> **本轮只有文档，没有可运行实现；从 M0 开始。**

---

## 0. 共同约束

- 不改 `vendor/` 里的第三方源码；需要补丁放 `patches/` 并写原因。
- 不改旧项目 `digital_human_chatbot`，除非任务明确写“集成旧 API”。
- 不提交 token/key/微信数据库路径/真实聊天。
- 不自动登录 QQ/微信；扫码由用户完成。
- 不把 QCE 源码静态链接进主服务；QCE 是 sidecar。
- 默认“先预览后写日历”；不自动提交。
- 清理必须走白名单；禁止任意路径删除。
- 每个任务先写测试，再接真实账号。

### 任务依赖图

```text
M0 spike（QCE API + 微信 CLI）
   ├─► A QCE adapter ──┐
   └─► B WeChat adapter ┴─► C orchestrator/API ──► D UI ──► E E2E/验收
                                                        └─► F 许可证/安全审查
```

写范围有重叠时先协调：`src/adapters/` 只能对应负责人改；C 不要改 adapter 内部；D 不要改后端。

---

## M0. 集成 Spike（先做，不写主流程）

**目标**：验证两个 sidecar 的真实调用方式，产出最小可重复命令。

### M0-Q：QCE API spike

- 启动 QCE（用户已扫码小号）
- 读取 `%USERPROFILE%\.qq-chat-exporter\security.json` 的 token（只在内存）
- 验证：
  - `GET /api/system/info`
  - `GET /api/groups` / `friends`
  - `POST /api/messages/export`（一个会话，JSON，文本）
  - `GET /api/tasks/<id>` 到完成
- 记录真实请求/响应（脱敏）到 `docs/spikes/QCE.md`
- 不写正式代码；可以写 `scripts/qce_spike.py`

**完成标准**：能从列表拿到 peer 字段，创建任务，拿到 `filePath`，读取 JSON。

### M0-W：微信 CLI spike

- 在 `vendor/wechat-src/wechat-chat-export-1.4.0` 旁建独立 venv，安装 requirements
- 验证：
  - `python cli.py --help`
  - `python cli.py "<测试会话>" --out <临时目录>`
  - 读 `chat_full_parsed.json`
  - `python cli.py --clear-sensitive-cache`
- 记录版本/依赖/失败到 `docs/spikes/WECHAT.md`
- **不要**把依赖装进旧项目 env

**完成标准**：一条命令能导出文本 JSON，退出后 temp 清理。

### M0 决策输出

- QCE 实际 API base/headers/字段（更新 `SOURCE_ANALYSIS.md`）
- 微信用源码 CLI 还是 GUI 自动化（默认 CLI）
- 旧项目集成方式：HTTP API（推荐）还是复制模块

---

## A. QCE 适配器

**写范围**

```text
src/adapters/base.py
src/adapters/qce.py
tests/test_qce_adapter.py
docs/spikes/QCE.md
```

**要求**

- 实现 `ChatAdapter`：`status/list_chats/export`
- token 从 `%USERPROFILE%\.qq-chat-exporter\security.json` 读；不写日志/配置
- `/api/system/info` 判断 `mode=standalone`、`napcat.online`
- 分页列表；映射 group/friend
- 创建导出任务/轮询；每个会话一个任务
- 只读 JSON；忽略 TXT/MD
- 超时/取消/失败错误码
- mock HTTP 测试，不连真实 QQ

**验收**

- mock 服务器覆盖 status/401/standalone/导出完成/失败/超时
- 真实 spike 能导出 1 个会话 JSON
- 不泄漏 token，不读微信/QQ 数据库

---

## B. 微信适配器

**写范围**

```text
src/adapters/wechat.py
tests/test_wechat_adapter.py
docs/spikes/WECHAT.md
```

**要求**

- 版本检测 ≥4.1.12；4.0.x 返回 `WECHAT_VERSION_UNSUPPORTED`
- 源码 CLI 子进程；`cwd`/python/`--out` 可配
- 每个会话独立目录；只读 JSON
- 超时/退出码/缺文件错误
- 清理调用 API 或 `--clear-sensitive-cache`
- mock subprocess 测试，不读真实微信

**验收**

- 4.1.15/4.2.0.53 支持路径
- 4.0.5 拒绝且不产生导出
- 超时/失败不清理成功文件，交由编排器
- 真实 spike 能导出 1 个文本会话

---

## C. 编排器/配置/API

**写范围**

```text
src/server.py
src/config.py
src/orchestrator.py
src/pipeline/*.py
tests/test_orchestrator.py
```

**要求**

- 配置 schema（见 `INTEGRATION_SPEC.md`）
- 单 run 锁、阶段状态、错误汇总
- 单来源失败不阻塞另一个
- 只读 JSON、去重、候选生成
- 复用旧项目 API 或复制模块（M0 决策）
- `POST /api/commit` 走旧日历/本地 store
- 清理只在 commit 成功后执行
- 不自动登录/自动 commit

**验收**

- 模拟 QQ 成功/微信失败 → 仍返回 QQ 候选
- 两来源都失败 → 明确失败
- 重复 run 不重复写日历
- 清理失败 → partial 状态+路径，不吞错

---

## D. 单页 UI

**写范围**

```text
web/index.html
web/app.js
web/style.css
tests/ui_smoke.*
```

**要求**

- 单页：来源卡片、已选会话、时间范围、一键同步、阶段进度、候选、清理开关
- 空/错误/未登录/版本不支持状态
- 候选可勾选/编辑；写入需确认
- 清理默认开；显示释放 MB
- 不显示 token/key/原始正文到日志
- 复用 `/api/*`

**验收**

- 无来源/无候选/失败状态可操作
- 一键按钮在运行中禁用
- 清理开关能影响 cleanup 请求
- 移动端/窄窗不崩

---

## E. 测试/验收

**写范围**

```text
tests/fixtures/*（合成的 QCE/微信 JSON）
tests/test_e2e.py
docs/ACCEPTANCE.md
```

**要求**

- 只用合成 fixtures；不放真实账号数据
- 覆盖：
  - QCE/微信 JSON 解析
  - 目录 JSON 优先
  - 单来源失败
  - commit 去重
  - cleanup 白名单/保护路径
  - token 不写日志
- 提供 `scripts/run_e2e.ps1`（可选）

**验收**

- 不接真实账号也能跑全链路
- 清理断言：原始目录删除、temp 删除、微信原始库不存在/未删
- 输出验收报告

---

## F. 许可证/安全审查（可与 E 并行）

**写范围**

```text
THIRD_PARTY_NOTICES.md
docs/SECURITY_REVIEW.md
```

**要求**

- QCE GPL-3.0：确认 sidecar 分发方式、源码提供义务
- 微信 Apache-2.0：保留 LICENSE/NOTICE
- 检查依赖许可证
- 检查日志/配置/token 泄漏
- 检查清理白名单没有任意路径
- 检查 UI 不自动登录/不自动 commit
- 输出“可分发/不可分发”的结论

**验收**

- 第三方 NOTICE 完整
- 没有把 GPL 代码复制进主服务的证据
- 清理白名单测试通过

---

## 任务优先级

1. M0-Q / M0-W（1 天）
2. A / B（可并行）
3. C
4. D
5. E/F
6. 真实小号验收

## 禁止事项

- ❌ 在 `vendor/` 直接改第三方源码
- ❌ 把 QCE `qce-server.exe`/NapCat 打进主安装包而不做 GPL 合规
- ❌ 自动扫码/自动登录/保存 token
- ❌ 自动把候选写日历（绕过确认）
- ❌ 删除微信原始数据库
- ❌ 用真实聊天做 fixture
- ❌ 用 4.0.x 却显示“兼容”

## 交接产出要求

每个子任务完成时提交：

```text
1. 改了哪些文件（相对路径）
2. 测试命令 + 结果
3. 是否接触真实账号（应为否）
4. 已知失败/限制
5. 给下一个任务的接口说明
```

