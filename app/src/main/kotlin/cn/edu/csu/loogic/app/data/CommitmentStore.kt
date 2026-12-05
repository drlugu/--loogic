package cn.edu.csu.loogic.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentDirection
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.Evidence
import cn.edu.csu.loogic.core.commitment.Owner
import cn.edu.csu.loogic.core.commitment.TimeBaseSource
import cn.edu.csu.loogic.core.commitment.TimeExpr
import cn.edu.csu.loogic.core.commitment.TimePrecision

/**
 * 承诺的本地持久化（SQLite，无网络、无 Room）。
 *
 * 只存"展示与操作需要"的字段；时间按 [TimeExpr] 的语义字段拆列存储，
 * 读取时用工厂重建，保证与内存中的契约一致。
 */
class CommitmentStore(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE (
                id TEXT PRIMARY KEY,
                direction TEXT NOT NULL,
                owner_type TEXT NOT NULL,
                owner_name TEXT,
                owner_extra TEXT,
                what TEXT NOT NULL,
                time_present INTEGER NOT NULL,
                time_raw TEXT,
                time_base INTEGER,
                time_zone TEXT,
                time_precision TEXT,
                time_start INTEGER,
                time_end INTEGER,
                time_deadline INTEGER,
                message_id TEXT NOT NULL,
                quote TEXT NOT NULL,
                received_at INTEGER NOT NULL,
                conversation_key TEXT NOT NULL,
                sender TEXT,
                source_package TEXT,
                confidence REAL NOT NULL,
                needs_confirm INTEGER NOT NULL,
                status TEXT NOT NULL,
                extracted_at INTEGER NOT NULL,
                condition TEXT,
                place TEXT,
                calendar_event_id INTEGER
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE $TABLE_PROCESSED (
                message_id TEXT PRIMARY KEY,
                processed_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 数据安全底线：承诺是用户数据，升级必须写显式迁移（ALTER TABLE），禁止删表重建。
        // 目前只有 v1，正常情况下不会走到这里；若未来改了 DB_VERSION 却没写迁移，
        // 宁可让问题在开发/测试期立刻暴露，也不要静默清空用户的全部承诺。
        throw IllegalStateException(
            "缺少 v$oldVersion → v$newVersion 的数据库迁移：请实现显式迁移，而不是删表重建",
        )
    }

    /** 插入或更新；返回 true 表示新插入。更新时保留已写入的日历事件 ID。 */
    fun save(commitment: Commitment): Boolean {
        val db = writableDatabase
        val existingEventId = calendarEventId(commitment.id)
        val exists = existingEventId != null || find(commitment.id) != null
        db.insertWithOnConflict(
            TABLE,
            null,
            toValues(commitment, existing = exists, eventId = existingEventId),
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        return !exists
    }

    fun setCalendarEventId(id: String, eventId: Long) {
        val values = ContentValues().apply { put("calendar_event_id", eventId) }
        writableDatabase.update(TABLE, values, "id = ?", arrayOf(id))
    }

    fun calendarEventId(id: String): Long? {
        readableDatabase.query(TABLE, arrayOf("calendar_event_id"), "id = ?", arrayOf(id), null, null, null)
            .use { cursor ->
                if (!cursor.moveToFirst()) return null
                return if (cursor.isNull(0)) null else cursor.getLong(0)
            }
    }

    fun find(id: String): Commitment? {
        readableDatabase.query(TABLE, null, "id = ?", arrayOf(id), null, null, null).use { cursor ->
            return if (cursor.moveToFirst()) fromCursor(cursor) else null
        }
    }

    fun all(): List<Commitment> {
        readableDatabase.query(TABLE, null, null, null, null, null, "extracted_at DESC").use { cursor ->
            val list = mutableListOf<Commitment>()
            while (cursor.moveToNext()) list += fromCursor(cursor)
            return list
        }
    }

    fun delete(id: String) {
        writableDatabase.delete(TABLE, "id = ?", arrayOf(id))
    }

    fun isProcessed(messageId: String): Boolean {
        readableDatabase.query(TABLE_PROCESSED, arrayOf("message_id"), "message_id = ?", arrayOf(messageId), null, null, null)
            .use { return it.moveToFirst() }
    }

    fun markProcessed(messageId: String, atMillis: Long) {
        val values = ContentValues().apply {
            put("message_id", messageId)
            put("processed_at", atMillis)
        }
        writableDatabase.insertWithOnConflict(TABLE_PROCESSED, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * 清理过旧的「已处理消息」标记，返回删除条数。
     *
     * 原文超过保留天数会被删除，对应标记留着也没有意义（旧通知重投时本来就会被时效窗口拦掉），
     * 但 `processed_messages` 旧实现只增不减，长期使用会无界增长。
     */
    fun purgeProcessedBefore(cutoffMillis: Long): Int =
        writableDatabase.delete(TABLE_PROCESSED, "processed_at < ?", arrayOf(cutoffMillis.toString()))

    fun clearAll() {
        writableDatabase.delete(TABLE, null, null)
        writableDatabase.delete(TABLE_PROCESSED, null, null)
    }

    // ---- 映射 ----

    private fun toValues(commitment: Commitment, existing: Boolean, eventId: Long?): ContentValues = ContentValues().apply {
        put("id", commitment.id)
        put("direction", commitment.direction.name)
        putOwner(commitment.owner)
        put("what", commitment.what)

        val time = commitment.time
        put("time_present", if (time == null) 0 else 1)
        if (time != null) {
            put("time_raw", time.raw)
            put("time_base", time.baseMillis)
            put("time_zone", time.parseZoneId)
            put("time_precision", time.precision.name)
            time.startMillis?.let { put("time_start", it) }
            time.endMillis?.let { put("time_end", it) }
            put("time_deadline", if (time.isDeadline) 1 else 0)
        }

        put("message_id", commitment.evidence.messageId)
        put("quote", commitment.evidence.quote)
        put("received_at", commitment.evidence.messageReceivedAtMillis)
        put("conversation_key", commitment.evidence.conversationKey)
        put("sender", commitment.evidence.sender)
        put("source_package", commitment.evidence.sourcePackage)
        put("confidence", commitment.confidence.toDouble())
        put("needs_confirm", if (commitment.needsConfirm) 1 else 0)
        put("status", commitment.status.name)
        put("extracted_at", commitment.extractedAtMillis)
        put("condition", commitment.condition)
        put("place", commitment.place)
        if (existing) {
            if (eventId != null) put("calendar_event_id", eventId) else putNull("calendar_event_id")
        } else {
            putNull("calendar_event_id")
        }
    }

    private fun ContentValues.putOwner(owner: Owner) {
        when (owner) {
            Owner.Self -> {
                put("owner_type", "SELF"); putNull("owner_name"); putNull("owner_extra")
            }
            is Owner.Person -> {
                put("owner_type", "PERSON"); put("owner_name", owner.displayName)
                put("owner_extra", owner.identifier)
            }
            is Owner.Group -> {
                put("owner_type", "GROUP"); put("owner_name", owner.displayName)
                put("owner_extra", owner.memberCount?.toString())
            }
            Owner.Unknown -> {
                put("owner_type", "UNKNOWN"); putNull("owner_name"); putNull("owner_extra")
            }
        }
    }

    private fun fromCursor(cursor: android.database.Cursor): Commitment {
        val time = if (cursor.getInt(cursor.getColumnIndexOrThrow("time_present")) == 1) {
            buildTime(cursor)
        } else {
            null
        }

        return Commitment(
            id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
            direction = CommitmentDirection.valueOf(cursor.getString(cursor.getColumnIndexOrThrow("direction"))),
            owner = readOwner(cursor),
            what = cursor.getString(cursor.getColumnIndexOrThrow("what")),
            time = time,
            evidence = Evidence(
                messageId = cursor.getString(cursor.getColumnIndexOrThrow("message_id")),
                quote = cursor.getString(cursor.getColumnIndexOrThrow("quote")),
                messageReceivedAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow("received_at")),
                conversationKey = cursor.getString(cursor.getColumnIndexOrThrow("conversation_key")),
                sender = cursor.getString(cursor.getColumnIndexOrThrow("sender")),
                sourcePackage = cursor.getString(cursor.getColumnIndexOrThrow("source_package")),
            ),
            confidence = cursor.getDouble(cursor.getColumnIndexOrThrow("confidence")).toFloat(),
            needsConfirm = cursor.getInt(cursor.getColumnIndexOrThrow("needs_confirm")) == 1,
            status = CommitmentStatus.valueOf(cursor.getString(cursor.getColumnIndexOrThrow("status"))),
            extractedAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow("extracted_at")),
            condition = cursor.getString(cursor.getColumnIndexOrThrow("condition")),
            place = cursor.getString(cursor.getColumnIndexOrThrow("place")),
        )
    }

    private fun buildTime(cursor: android.database.Cursor): TimeExpr? {
        val raw = cursor.getString(cursor.getColumnIndexOrThrow("time_raw")) ?: return null
        val base = cursor.getLong(cursor.getColumnIndexOrThrow("time_base"))
        val zone = cursor.getString(cursor.getColumnIndexOrThrow("time_zone")) ?: return null
        val precision = TimePrecision.valueOf(cursor.getString(cursor.getColumnIndexOrThrow("time_precision")))
        val start = cursor.getLongOrNull("time_start")
        val end = cursor.getLongOrNull("time_end")
        val deadline = cursor.getInt(cursor.getColumnIndexOrThrow("time_deadline")) == 1

        return runCatching {
            when {
                precision == TimePrecision.VAGUE -> TimeExpr.vague(raw, base, zone)
                deadline && start != null && end != null && start == end -> TimeExpr.deadlineAt(raw, base, start, zone)
                deadline && start != null && end != null -> TimeExpr.deadlineWindow(raw, base, start, end, zone)
                start != null && end != null && start == end -> TimeExpr.instant(raw, base, start, zone)
                start != null && end != null -> TimeExpr.window(raw, base, start, end, precision, zone)
                else -> null
            }
        }.getOrNull()
    }

    private fun readOwner(cursor: android.database.Cursor): Owner = when (
        cursor.getString(cursor.getColumnIndexOrThrow("owner_type"))
    ) {
        "SELF" -> Owner.Self
        "PERSON" -> Owner.Person(
            cursor.getString(cursor.getColumnIndexOrThrow("owner_name")) ?: "对方",
            cursor.getString(cursor.getColumnIndexOrThrow("owner_extra")),
        )
        "GROUP" -> Owner.Group(
            cursor.getString(cursor.getColumnIndexOrThrow("owner_name")) ?: "群",
            cursor.getString(cursor.getColumnIndexOrThrow("owner_extra"))?.toIntOrNull(),
        )
        else -> Owner.Unknown
    }

    private fun android.database.Cursor.getLongOrNull(column: String): Long? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getLong(index)
    }

    companion object {
        private const val DB_NAME = "loogic_commitments.db"
        private const val DB_VERSION = 1
        private const val TABLE = "commitments"
        private const val TABLE_PROCESSED = "processed_messages"
    }
}
