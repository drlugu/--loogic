# ADR 0002：不引入 Room 与 DI 框架

- 状态：已采纳
- 日期：2026-11-22

## 背景

Android 生态的默认答案是 Room + Hilt。但本项目有两个具体约束：
一是四人团队、五十余天，构建失败一次的代价远高于省下的样板代码；
二是复赛会过 AI 代码评测，构建越确定越好。

## 决定

- 持久化用 `SQLiteOpenHelper` 手写 SQL，一张表、三个索引；
- 装配用一个 20 行的 `IngestRuntime` 单例（`IngestSettings` + `IngestRepository`）。

## 理由

1. **Room 需要 KSP 代码生成**。KSP 版本必须与 Kotlin 版本严格对应，升级 Kotlin 就要跟着升 KSP，这是团队里最典型的"动了别人的代码"事故源。
2. **本阶段只有一张表**。Room 的价值（关系映射、迁移校验）在这里体现不出来；`INSERT OR IGNORE` 一行就能表达幂等写入。
3. **Hilt 需要注解处理器 + 模块化配置**。而 `NotificationListenerService` 由系统实例化，拿不到构造注入，最终仍需要一个静态入口；不如一开始就写清楚这个入口。

## 后果

**好处**：构建链只有 AGP + Kotlin 两个插件，没有注解处理；任何人 clone 后第一次构建的失败面很小。

**代价**：手写 SQL 与游标映射容易漏字段。缓解措施是 `SqliteRawMessageStore` 里列名全部提成常量，并计划在 M2 增加一次仓储层集成测试。

**什么时候重新考虑**：表超过 3 张，或出现跨表事务需求。届时迁 Room 的迁移路径已经写在 SQLite 版本号里（当前 `DATABASE_VERSION = 1`）。
