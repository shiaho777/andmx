package com.andmx.data

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.PrimaryKey
import androidx.room.withTransaction
import androidx.room.invalidationTrackerFlow
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.yield

@Fts4
@Entity(tableName = "message_terms")
data class MessageTerms(val terms: String)

@Entity(tableName = "pending_terms")
data class PendingTerms(@PrimaryKey val id: Long)

data class SearchDocument(val id: Long, val content: String)

internal object MessageIndex {
    private const val MAX_CHARS = 8192

    fun install(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS terms_insert AFTER INSERT ON messages
            WHEN NEW.role IN ('user','assistant') BEGIN INSERT OR IGNORE INTO pending_terms VALUES(NEW.id); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS terms_delete AFTER DELETE ON messages
            BEGIN DELETE FROM message_terms WHERE rowid=OLD.id; DELETE FROM pending_terms WHERE id=OLD.id; END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS terms_change AFTER UPDATE OF content,role ON messages
            BEGIN DELETE FROM message_terms WHERE rowid=OLD.id;
            INSERT OR IGNORE INTO pending_terms VALUES(NEW.id); END""")
    }

    private fun ascii(c: Char) = if (c in 'A'..'Z') c.lowercaseChar().code else c.code

    private fun grams(text: String, limit: Int): Set<Int> {
        val result = LinkedHashSet<Int>()
        for (i in 1 until text.length) {
            result.add((ascii(text[i - 1]) shl 16) or ascii(text[i]))
            if (result.size == limit) break
        }
        return result
    }

    private fun token(value: Int) = "g" + value.toUInt().toString(36)

    fun terms(text: String): String = if (text.length > MAX_CHARS) "oversize"
        else grams(text, MAX_CHARS).joinToString(" ", transform = ::token)

    private fun query(text: String) = grams(text, 12).joinToString(" ", transform = ::token)

    fun search(term: String, archived: Boolean): androidx.sqlite.db.SupportSQLiteQuery {
        val scope = if (archived) 1 else 0
        return androidx.sqlite.db.SimpleSQLiteQuery("""
        WITH frequent AS (
            SELECT 1 FROM (SELECT id FROM conversations WHERE archived=?1 ORDER BY id DESC LIMIT 6) c
            WHERE instr(lower((SELECT content FROM messages WHERE conversationId=c.id
                AND role IN ('user','assistant') ORDER BY id DESC LIMIT 1)), lower(?2)) > 0
            LIMIT 1 OFFSET 3
        ), candidates AS (
            SELECT rowid AS id FROM message_terms WHERE message_terms MATCH ?3
            UNION ALL SELECT rowid FROM message_terms WHERE message_terms MATCH 'oversize'
            UNION ALL SELECT id FROM pending_terms LIMIT CASE WHEN EXISTS (SELECT 1 FROM frequent) THEN 0 ELSE 1025 END
        ), dense AS (
            SELECT 1 WHERE EXISTS (SELECT 1 FROM frequent) OR EXISTS (SELECT 1 FROM candidates LIMIT 1 OFFSET 1024)
        )
        SELECT c.id AS conversationId, m.id AS messageId,
               substr(m.content, max(1, instr(lower(m.content), lower(?2)) - 24), 140) AS excerpt
        FROM conversations c JOIN messages m ON m.conversationId=c.id
        WHERE NOT EXISTS (SELECT 1 FROM dense) AND c.archived=?1 AND m.id IN (
            SELECT max(candidate.id) FROM messages candidate
            WHERE candidate.id IN (SELECT id FROM candidates)
              AND candidate.role IN ('user','assistant')
              AND instr(lower(candidate.content),lower(?2)) > 0 GROUP BY candidate.conversationId
        )
        UNION ALL
        SELECT c.id AS conversationId, m.id AS messageId,
               substr(m.content, max(1, instr(lower(m.content), lower(?2)) - 24), 140) AS excerpt
        FROM conversations c JOIN messages m ON m.id = (
            SELECT candidate.id FROM messages candidate
            WHERE candidate.conversationId = c.id AND candidate.role IN ('user','assistant')
              AND instr(lower(candidate.content), lower(?2)) > 0
            ORDER BY candidate.id DESC LIMIT 1
        )
        WHERE EXISTS (SELECT 1 FROM dense) AND c.archived=?1
        """, arrayOf<Any>(scope, term, query(term)))
    }

    suspend fun drain(db: AndmxDatabase) {
        val dao = db.dao()
        while (true) {
            val rows = dao.pendingDocuments()
            if (rows.isEmpty()) return
            val batch = rows.map { it to terms(it.content) }
            db.withTransaction {
                for ((row, tokens) in batch) {
                    if (dao.completeDocument(row.id, row.content) == 1) {
                        db.openHelper.writableDatabase.execSQL(
                            "INSERT OR REPLACE INTO message_terms(rowid,terms) VALUES(?,?)", arrayOf<Any>(row.id, tokens),
                        )
                    }
                }
            }
            yield()
        }
    }

    suspend fun maintain(db: AndmxDatabase) {
        db.invalidationTrackerFlow("messages").collect {
            delay(250)
            try {
                drain(db)
            } catch (failure: android.database.sqlite.SQLiteException) {
                android.util.Log.w("MessageIndex", "Search will include pending messages", failure)
            }
        }
    }
}
