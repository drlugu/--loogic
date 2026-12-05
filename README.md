# 应诺 Loogic

> 年轻人的待办不在待办软件里，而在聊天记录里。
> 「应诺」在用户授权下，把聊天里说出口的**承诺**抽出来，变成能落地、能提醒、能对账的安排。

本项目参加**第二十届全国大学生软件创新大赛**，赛题二「AI 融入日常」。

---

## 现在做到哪了

| 板块 | 内容 | 状态 |
|---|---|---|
| **M7 工程底座** | 四模块分层（`core` / `ingest` / `app` / `tools:evaluator`）、版本目录、CI、lint、ADR、提交规范 | ✅ 完成 |
| **M1 消息接入** | 通知监听 / 无障碍补全 / 分享入口 / 手动录入 / 幂等去重 / 可信度分级 / SQLite 持久化 / 自检页 | ✅ 可编译、单测与 lint 全绿 |
| **M1 真机验证** | 各机型的通知可读性实测 | ⏳ 待真机执行，表格见 [docs/m1-消息接入.md](docs/m1-消息接入.md) |
| **M3 对账与冲突** | 冲突检测（左闭右开、严重程度分级）、改约建议（每天一个候选、避开周末） | ✅ 完成，有单测覆盖 |
| **M6 评测脚手架** | 标注 schema、合成样例、CLI 评测（P/R/F1 + 字段级 + 分来源）、时间解析评测（32 条合成语料） | ✅ 工具完成，真实标注集待采集 |
| **M2 承诺抽取** | 契约冻结 + **规则抽取器**（事项/时间片段/方向/责任人）+ T3 装配链（绑定、歧义、身份、定位） | ✅ 代码完成，真机与真实样本待验证 |
| **M4 落地与提醒** | 日历事件映射（截止任务不写日历）、系统日历写入、AlarmManager 提醒、状态机流转 | ✅ 代码完成（确认后不写日历的缺陷已修复并补测试），待真机验证 |
| **M5 交互** | 三屏（采集/待确认/日历）、确认后写日历、权限引导 | ✅ 代码完成，待真机验证 |

## 模块结构

```
core/    纯 Kotlin（JVM），不依赖 Android
         数据契约 + 采集管线 + 冲突检测 + 改约建议 + 时间解析 + 抽取 + 装配 + 日历事件映射
ingest/  Android library
         通知监听、无障碍、SQLite、设置、自检报告
app/     Android application
         三屏界面（采集/待确认/日历）、日历写入、提醒、承诺本地存储
tools/   构建脚本与评测工具（evaluator：标注集对比；timebench：时间解析评测）
datasets/ 标注集格式与合成样例（真实标注含聊天内容，不入库）
```

依赖方向单向：`app → ingest → core`。`core` 里没有一个 Android 类，所以整条采集规则可以在电脑上跑单元测试，不需要真机、不需要模拟器。

## 立即上手

```bash
# 环境：JDK 17（AGP 8.13 要求）
git clone https://github.com/drlugu/--loogic.git
cd --loogic

./gradlew test            # 单元测试：core 纯逻辑 + app 层 Robolectric
./gradlew lintDebug       # 静态检查
./gradlew assembleDebug   # 产出 app/build/outputs/apk/debug/
./gradlew :tools:evaluator:run --args="--labels datasets/labeling/sample-labels.jsonl --predictions datasets/labeling/sample-predictions.jsonl --out reports/eval-sample.md"   # 评测工具自检
```

Windows 用 `gradlew.bat`。首次构建会下载 Gradle 与依赖，约 300 MB；
首次跑单元测试还会由 Gradle 下载 Robolectric 的 android-all 运行库（约 200 MB，构建目录内离线读取，不写用户目录）。

> 本机已把 JDK 17 与 Android SDK 装在 `.toolchain/`（不入库），可用 `tools\gradle.cmd` 一键构建，
> 它会把 `JAVA_HOME` / `ANDROID_HOME` / `GRADLE_USER_HOME` 接到工作区再调用 wrapper。

> **网络**：`gradle/wrapper/gradle-wrapper.properties` 默认指向腾讯云镜像，
> 因为直连 `services.gradle.org` 在国内常超时。海外网络可改回官方源，文件里有注释说明。

真机安装后请按 [docs/m1-消息接入.md](docs/m1-消息接入.md) 的六项实验（E1–E6）走一遍，并填写第五节实测表。

## 三个必须记住的设计决定

1. **不申请 INTERNET 权限**。聊天原文只落本地库，永不上传。这不是口号，是 `AndroidManifest.xml` 里没有那条权限。
2. **判断只写在 `core` 里**。`IngestPipeline` 是纯函数式的：输入一条通知载荷 + 上下文，输出接受的消息与被拒绝的原因。Android 层只负责把系统对象翻译成载荷。
3. **每条丢弃都要能解释**。`RejectReason` 的计数直接显示在自检页，用来发现「微信关闭了通知详情」这类致命问题。

## 文档

- [架构与数据流](docs/architecture.md)
- [M1 消息接入规格与实测](docs/m1-消息接入.md)
- [M2 时间语义（冻结）](docs/m2-时间语义.md)
- [T2 时间解析方案](docs/t2-时间解析方案.md)
- [T3 集成设计（抽取×解析×装配）](docs/t3-集成设计.md)
- [M4/M5 日历与界面](docs/m4-m5-日历与界面.md)
- [真机验证清单（逐项打勾）](docs/真机验证清单.md)
- [真实标注集采集流程](docs/真实标注集采集流程.md)
- [标注与评测](docs/标注与评测.md)
- [权限与隐私](docs/权限与隐私.md)
- [架构决策记录](docs/adr/)
- [路线图](docs/roadmap.md)
- [最终验收核对清单](docs/最终验收核对清单.md)
- [六份参赛材料](docs/materials/README.md)
- [自主开发日志](docs/开发日志.md)
- [贡献指南](CONTRIBUTING.md)

## 许可

MIT，见 [LICENSE](LICENSE)。
