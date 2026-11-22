# 采集库混淆规则
# 目前不需要保留任何类：对外暴露的只有 IngestRuntime 与 data/platform 下的公开类，
# 它们由 app 模块直接引用，R8 会自动保留可达类。
