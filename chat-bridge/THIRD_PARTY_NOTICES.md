# 第三方源码与许可证声明

本项目 `chat-bridge` 以**独立 sidecar/子进程**方式集成第三方工具；源码快照仅用于接口分析、构建与合规审查。

## 1. QQ Chat Exporter（QCE）

- 上游：https://github.com/shuakami/qq-chat-exporter
- 版本：v6.4.3
- 许可证：**GNU General Public License v3.0**
- 本仓库快照：`vendor/qce-src/qq-chat-exporter-6.4.3/`
- 完整许可证：`vendor/qce-src/qq-chat-exporter-6.4.3/LICENSE`
- 依赖：NapCat、QQNT、Rust/Node 构建链（以源码为准）

### 分发要求

- 如果分发 QCE 二进制、修改版或基于其代码的衍生作品，必须遵守 GPL-3.0：提供对应源码/许可证/修改说明。
- **不要**把 QCE 源码复制进闭源主程序。
- 推荐：QCE 作为用户自行安装的独立程序，`chat-bridge` 只通过本地 HTTP API 调用；安装包中附上本声明和上游链接。
- 如果未来直接分发打包了 QCE 的安装器，需单独做 GPL 合规评估。

## 2. wechat-chat-export

- 上游：https://github.com/zhuzhangxue/wechat-chat-export
- 版本：v1.4.0
- 许可证：**Apache License 2.0**
- 本仓库快照：`vendor/wechat-src/wechat-chat-export-1.4.0/`
- 完整许可证：`vendor/wechat-src/wechat-chat-export-1.4.0/LICENSE`
- 依赖：`wechatauto-replica==1.2.4.4`、`zstandard`、`Pillow`、`psutil`、`imageio-ffmpeg`、`sherpa-onnx`、`soundfile`（以 `requirements.txt` 为准）

### 分发要求

- 保留 Apache-2.0 LICENSE 和 NOTICE（如有）。
- 修改文件需标注。
- 不要移除版权/许可声明。
- 如果以子进程调用用户自装版本，仍建议在文档中保留来源与许可证链接。

## 3. QQNT_CHLExport / qq_dump_db

- 上游：https://github.com/CRClangMC/QQNT_CHLExport
- 本仓库快照：`vendor/qqnt-chl/`
- 许可证：**MIT License**（`vendor/qqnt-chl/LICENSE`）
- 内置工具：`vendor/qqnt-chl/qq_dump_db/qq_dump_db.exe`（NapNeko/qq_dump_db，MIT）
- 用法：独立 worker 子进程调用；不注入 QQ、不修改 QQ，只读进程内存取 SQLCipher 密钥并解密本地库。
- 注意：`qq_dump_db.exe` 未签名；只用于本人/已授权账号；明文临时库必须清理。

## 4. protobuf runtime

- 组件：protobuf 6.31.1（`vendor/pydeps/`）
- 许可证：**BSD-3-Clause**
- 用途：匹配 QQNT_CHLExport 的 `element_pb2.py` gencode，避免与系统 protobuf 5.x 冲突。
- 完整许可证：`vendor/pydeps/protobuf-6.31.1.dist-info/LICENSE`

## 5. 本项目自有代码

旧项目 `digital_human_chatbot` 的以下模块为项目自有代码（未使用第三方 GPL 代码）：

```text
modules/chat_import.py
modules/chat_extract.py
modules/chat_cleanup.py
modules/timetable_store.py
webui/chat-extract.*
tools/chat_mvp.py
tests/selftest_chat_*
```

新项目复制/调用这些模块时，保留原项目版权/说明即可；不要与 QCE GPL 代码静态混合。

## 6. 风险提示

- QCE/NapCat 是非官方 QQ 工具，账号风险高。
- 微信导出器读取/解密本机数据库，版本敏感、隐私风险高。
- 两个工具都只能用于**本人/已授权**数据。
- 用户必须自行确认第三方工具来源、版本和许可；本项目不提供账号/数据担保。
- 不要把 token/key/真实聊天/数据库文件提交到 Git。

## 7. 版本记录

| 组件 | 快照版本 | 许可证 | 快照位置 |
|---|---|---|---|
| QQNT_CHLExport | 源码快照 | MIT | `vendor/qqnt-chl/` |
| protobuf | 6.31.1 | BSD-3-Clause | `vendor/pydeps/` |
| QCE | 6.4.3 | GPL-3.0 | `vendor/qce-src/qq-chat-exporter-6.4.3/`（不提交 git） |
| wechat-chat-export | 1.4.0 | Apache-2.0 | `vendor/wechat-src/wechat-chat-export-1.4.0/` |
