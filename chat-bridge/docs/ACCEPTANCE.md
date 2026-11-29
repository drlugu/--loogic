# chat-bridge 验收清单

> 验收必须基于**合成 fixtures**先跑通；真实小号只做最终人工验收。  
> 不把真实聊天/token/数据库加入仓库。

## A. Adapter

### QCE

- [ ] `status` 能区分：QCE 未启动、401、standalone、正常在线
- [ ] 列表能返回群/好友，字段映射符合 `INTEGRATION_SPEC.md`
- [ ] 导出请求的 `format=JSON`、时间范围、outputDir 正确
- [ ] 任务轮询到 completed/failed；超时有可读错误
- [ ] 只读 JSON，不读同级 TXT/MD
- [ ] token 不出现在日志/配置/响应
- [ ] mock HTTP 测试覆盖，不连接真实 QQ

### 微信

- [ ] 版本检测使用 `D:\Weixin\Weixin.exe` FileVersion；4.2.0.53 可用
- [ ] 4.0.x 返回 `WECHAT_VERSION_UNSUPPORTED`，不启动导出
- [ ] CLI 退出码/超时/缺 JSON 有明确错误
- [ ] 只读 `chat_full_parsed.json`
- [ ] 清理调用 `--clear-sensitive-cache` 或白名单
- [ ] mock subprocess 测试，不读真实微信

## B. 编排

- [ ] 单 run 锁；重复点击不并发
- [ ] QQ 成功/微信失败 → 返回 QQ 候选 + 微信错误
- [ ] 两来源都失败 → failed，无候选
- [ ] 导出后无消息 → empty，不崩溃
- [ ] 抽取失败 → 保留原始导出（供重试），不清理
- [ ] 日历写入成功后才清理
- [ ] 重复运行同一时间范围不重复写事件
- [ ] 清理失败 → partial，显示路径/错误

## C. UI

- [ ] 保存/恢复来源和会话配置
- [ ] 一键按钮运行中禁用，进度可见
- [ ] 未启动/未登录/版本不支持有空状态
- [ ] 候选可编辑、勾选；默认不自动提交
- [ ] 清理开关影响请求；显示释放 MB
- [ ] 不显示 token/key/完整敏感路径
- [ ] 窄窗口/高 DPI 不溢出

## D. 清理/隐私

- [ ] 删除 `outputs/chat-exports/**`
- [ ] 删除 `%TEMP%\wechat-chat-export-sensitive`
- [ ] 删除 `%TEMP%\wechatauto_db` / `wechatauto_keys`
- [ ] 拒绝微信原始数据目录
- [ ] 拒绝项目源码/日历/配置/任意用户目录
- [ ] 清理模块单元测试 ≥5 项通过
- [ ] 日志无正文/token/key/账号 ID

## E. 许可证

- [ ] QCE GPL-3.0 说明/源码义务已确认
- [ ] wechat-chat-export Apache-2.0 LICENSE 保留
- [ ] `THIRD_PARTY_NOTICES.md` 完整
- [ ] 没有把 QCE 源码复制进主服务
- [ ] 分发形态评估完成

## F. 真实小号验收（人工）

- [ ] QQ 测试小号：1 群 + 1 好友，只文本
- [ ] 微信 4.2+ 测试小号：1 私聊，只文本
- [ ] 一键 → 预览 → 写入 → 清理
- [ ] 导出目录/temp 无残留
- [ ] 日历出现预期事件；测试后删除
- [ ] 不截图/不记录账号信息
