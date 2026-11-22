package cn.edu.csu.loogic.core.store

import cn.edu.csu.loogic.core.model.RawMessage

/**
 * 内存实现。用途有两个：
 * 1. 单元测试的替身；
 * 2. 应用里的"演示模式"（评审演示时不依赖真机数据）。
 */
class InMemoryRawMessageStore(
    initial: List<RawMessage> = emptyList(),
) : RawMessageStore {

    private val lock = Any()
    private val items = LinkedHashMap<String, RawMessage>(initial.size.coerceAtLeast(16))

    init {
        initial.forEach { items[it.id] = it }
    }

    override fun insert(messages: List<RawMessage>): InsertResult {
        var inserted = 0
        var duplicates = 0
        synchronized(lock) {
            for (message in messages) {
                if (items.containsKey(message.id)) {
                    duplicates++
                } else {
                    items[message.id] = message
                    inserted++
                }
            }
        }
        return InsertResult(inserted = inserted, duplicates = duplicates)
    }

    override fun recent(limit: Int): List<RawMessage> {
        if (limit <= 0) return emptyList()
        synchronized(lock) {
            return items.values
                .sortedByDescending { it.receivedAtMillis }
                .take(limit)
        }
    }

    override fun countSince(sinceMillis: Long): Int =
        synchronized(lock) { items.values.count { it.receivedAtMillis >= sinceMillis } }

    override fun purgeBefore(cutoffMillis: Long): Int {
        var removed = 0
        synchronized(lock) {
            val iterator = items.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.value.receivedAtMillis < cutoffMillis) {
                    iterator.remove()
                    removed++
                }
            }
        }
        return removed
    }

    override fun clear(): Int {
        val size = synchronized(lock) {
            val n = items.size
            items.clear()
            n
        }
        return size
    }
}
