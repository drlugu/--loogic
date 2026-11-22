# 贡献指南

## 分支

| 分支 | 用途 |
|---|---|
| `main` | 始终可构建、测试可过。不直接提交 |
| `feat/m2-extract` | 功能分支，命名 `feat/`、`fix/`、`docs/`、`chore/` |
| `release/*` | 提交比赛材料时打的分支，冻结后只修 bug |

一次提交只做一件事。合并前必须 `./gradlew test lintDebug` 全绿。

## 提交信息

```
<类型>(<范围>): <一句话>

<为什么这么改，而不是改了什么>
```

类型：`feat` `fix` `refactor` `test` `docs` `chore` `perf`
范围：`core` `ingest` `app` `ci` `docs`

示例：

```
feat(core): 群聊汇总通知按 FLAG_GROUP_SUMMARY 丢弃

汇总通知与各条子通知内容重复，入库会让同一条消息出现两次，
并且会污染后续的抽取标注集。
```

## 代码约定

- `core` 模块**不得**引入 Android 依赖；判断逻辑一律写在这里，并配单元测试。
- Android 层只做翻译与装配，不写业务判断。
- 不做"顺手重构别人模块"的提交；要改先提 issue。
- 日志里**不打印消息正文**（隐私）。
- 新增丢弃原因必须同步 `RejectReason` 与 `docs/m1-消息接入.md` 的规则表。
- `.cmd` 文件只能用 ASCII：中文 Windows 的 cmd 按 OEM 代码页读取，非 ASCII 注释会导致脚本解析失败。

## AI 辅助编程留痕

赛事要求提交 AI 交互记录与 Agent 轨迹。约定：

- 每次用 AI 完成一个模块，把会话导出为 `docs/ai-logs/<日期>-<主题>.md`；
- 关键结论（为什么不用 Room、为什么 ID 用内容指纹）必须落到 ADR 里，
  不能只存在于聊天记录中。

## 提交材料前检查

- [ ] `./gradlew clean test lintDebug assembleDebug` 通过
- [ ] 新增/变更的行为有对应测试或文档
- [ ] 没有把含手机号、邮箱、导师信息的文件提交进仓库
- [ ] CHANGELOG 已更新
