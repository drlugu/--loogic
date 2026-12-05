package cn.edu.csu.loogic.ingest.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage
import cn.edu.csu.loogic.core.store.InsertResult
import cn.edu.csu.loogic.core.store.RawMessageStore

/**
 * SQLite 实现。
 *
 * 为什么不用 Room：M1 只需要一张表和一个幂等写入，Room 会引入 KSP 代码生成与
 * 一套额外的版本兼容矩阵；四个人、五十天的项目里，构建确定性比语法糖重要。
 * 代价是手写 SQL —— 但每条语句都能在评审时直接讲清楚。详见 docs/adr/0002。
 *
 * 写入用 CONFLICT_IGNORE：ID 是内容指纹（见 MessageIdFactory），
 * 重复通知天然落到同一行，不需要额外的去重表。
 */
class SqliteRawMessageStore(
    context: Context,
    databaseName: String = DEFAULT_DATABASE_NAME,
) : SQLiteOpenHelper(context.applicationContext, databaseName, null, DATABASE_VERSION), RawMessageStore {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(CREATE_TABLE)
        db.execSQL(CREATE_INDEX_RECEIVED_AT)
        db.execSQL(CREATE_INDEX_CONVERSATION)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 数据安全底线：升级必须写显式迁移（ALTER TABLE），不允许静默 no-op 导致后续查询缺列崩溃。
        // 目前只有 v1，正常情况下不会走到这里；若未来改了 DATABASE_VERSION 却没写迁移，让问题立刻暴露。
        throw IllegalStateException(
            "缺少 v$oldVersion → v$newVersion 的采集库迁移：请实现显式迁移，而不是静默 no-op",
        )
    }

    override fun insert(messages: List<RawMessage>): InsertResult {
        if (messages.isEmpty()) return InsertResult(inserted = 0, duplicates = 0)

        var inserted = 0
        var duplicates = 0

        writableDatabase.transaction {
            for (message in messages) {
                val rowId = insertWithOnConflict(
                    TABLE_NAME,
                    null,
                    toValues(message),
                    SQLiteDatabase.CONFLICT_IGNORE,
                )
                if (rowId == -1L) duplicates++ else inserted++
            }
        }
        return InsertResult(inserted = inserted, duplicates = duplicates)
    }

    override fun recent(limit: Int): List<RawMessage> {
        if (limit <= 0) return emptyList()
        val safeLimit = limit.coerceAtMost(MAX_QUERY_LIMIT)
        val result = ArrayList<RawMessage>(safeLimit)

        readableDatabase.rawQuery(
            "SELECT $COLUMNS FROM $TABLE_NAME ORDER BY $COL_RECEIVED_AT DESC LIMIT ?",
            arrayOf(safeLimit.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += fromCursor(cursor)
            }
        }
        return result
    }

    override fun countSince(sinceMillis: Long): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_NAME WHERE $COL_RECEIVED_AT >= ?",
            arrayOf(sinceMillis.toString()),
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    override fun purgeBefore(cutoffMillis: Long): Int =
        writableDatabase.delete(TABLE_NAME, "$COL_RECEIVED_AT < ?", arrayOf(cutoffMillis.toString()))

    override fun clear(): Int = writableDatabase.delete(TABLE_NAME, null, null)

    private fun toValues(message: RawMessage): ContentValues = ContentValues(11).apply {
        put(COL_ID, message.id)
        put(COL_SOURCE_PACKAGE, message.sourcePackage)
        put(COL_CONVERSATION_KEY, message.conversationKey)
        put(COL_CONVERSATION_TITLE, message.conversationTitle)
        put(COL_SENDER, message.sender)
        put(COL_TEXT, message.text)
        put(COL_RECEIVED_AT, message.receivedAtMillis)
        put(COL_CAPTURED_AT, message.capturedAtMillis)
        put(COL_CHANNEL, message.channel.name)
        put(COL_CONFIDENCE, message.confidence)
        put(COL_CONTENT_COMPLETE, if (message.contentComplete) 1 else 0)
    }

    private fun fromCursor(cursor: android.database.Cursor): RawMessage {
        val channelName = cursor.getString(cursor.getColumnIndexOrThrow(COL_CHANNEL))
        val channel = runCatching { IngestChannel.valueOf(channelName) }.getOrDefault(IngestChannel.NOTIFICATION)

        return RawMessage(
            id = cursor.getString(cursor.getColumnIndexOrThrow(COL_ID)),
            sourcePackage = cursor.getString(cursor.getColumnIndexOrThrow(COL_SOURCE_PACKAGE)),
            conversationKey = cursor.getString(cursor.getColumnIndexOrThrow(COL_CONVERSATION_KEY)),
            conversationTitle = cursor.getString(cursor.getColumnIndexOrThrow(COL_CONVERSATION_TITLE)),
            sender = cursor.getString(cursor.getColumnIndexOrThrow(COL_SENDER)),
            text = cursor.getString(cursor.getColumnIndexOrThrow(COL_TEXT)),
            receivedAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow(COL_RECEIVED_AT)),
            capturedAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow(COL_CAPTURED_AT)),
            channel = channel,
            confidence = cursor.getFloat(cursor.getColumnIndexOrThrow(COL_CONFIDENCE)),
            contentComplete = cursor.getInt(cursor.getColumnIndexOrThrow(COL_CONTENT_COMPLETE)) == 1,
        )
    }

    companion object {
        const val DEFAULT_DATABASE_NAME = "loogic_ingest.db"
        const val DATABASE_VERSION = 1

        private const val MAX_QUERY_LIMIT = 1_000

        private const val TABLE_NAME = "raw_message"
        private const val COL_ID = "id"
        private const val COL_SOURCE_PACKAGE = "source_package"
        private const val COL_CONVERSATION_KEY = "conversation_key"
        private const val COL_CONVERSATION_TITLE = "conversation_title"
        private const val COL_SENDER = "sender"
        private const val COL_TEXT = "text"
        private const val COL_RECEIVED_AT = "received_at"
        private const val COL_CAPTURED_AT = "captured_at"
        private const val COL_CHANNEL = "channel"
        private const val COL_CONFIDENCE = "confidence"
        private const val COL_CONTENT_COMPLETE = "content_complete"

        private const val COLUMNS =
            "$COL_ID, $COL_SOURCE_PACKAGE, $COL_CONVERSATION_KEY, $COL_CONVERSATION_TITLE, " +
                "$COL_SENDER, $COL_TEXT, $COL_RECEIVED_AT, $COL_CAPTURED_AT, " +
                "$COL_CHANNEL, $COL_CONFIDENCE, $COL_CONTENT_COMPLETE"

        private const val CREATE_TABLE = """
            CREATE TABLE IF NOT EXISTS $TABLE_NAME (
                $COL_ID TEXT PRIMARY KEY NOT NULL,
                $COL_SOURCE_PACKAGE TEXT NOT NULL,
                $COL_CONVERSATION_KEY TEXT NOT NULL,
                $COL_CONVERSATION_TITLE TEXT NOT NULL,
                $COL_SENDER TEXT,
                $COL_TEXT TEXT NOT NULL,
                $COL_RECEIVED_AT INTEGER NOT NULL,
                $COL_CAPTURED_AT INTEGER NOT NULL,
                $COL_CHANNEL TEXT NOT NULL,
                $COL_CONFIDENCE REAL NOT NULL,
                $COL_CONTENT_COMPLETE INTEGER NOT NULL
            )
        """

        private const val CREATE_INDEX_RECEIVED_AT =
            "CREATE INDEX IF NOT EXISTS idx_raw_message_received_at ON $TABLE_NAME ($COL_RECEIVED_AT DESC)"

        private const val CREATE_INDEX_CONVERSATION =
            "CREATE INDEX IF NOT EXISTS idx_raw_message_conversation ON $TABLE_NAME ($COL_CONVERSATION_KEY, $COL_RECEIVED_AT DESC)"
    }
}
