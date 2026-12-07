@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package meshsurvey.core.store

import cnames.structs.sqlite3
import cnames.structs.sqlite3_stmt
import kotlinx.cinterop.*
import meshsurvey.sqlite.*
import platform.Foundation.NSRecursiveLock

/** One Apple SQLite connection, serialized across the UI and background readers. */
class IosSqlDriver(path: String) : SqlDriver {
    private val lock = NSRecursiveLock()
    private var depth = 0
    private var connection: CPointer<sqlite3>? = open(path)
    private val db get() = checkNotNull(connection) { "Database is closed" }

    init {
        try {
            execute("PRAGMA foreign_keys=ON")
            if (path != ":memory:") {
                execute("PRAGMA journal_mode=WAL")
                execute("PRAGMA synchronous=FULL")
            }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private fun open(path: String): CPointer<sqlite3> = memScoped {
        val handle = alloc<CPointerVar<sqlite3>>()
        handle.value = null
        val result = sqlite3_open_v2(path, handle.ptr, SQLITE_OPEN_READWRITE or SQLITE_OPEN_CREATE, null)
        val opened = handle.value
        if (result != SQLITE_OK || opened == null) {
            val message = opened?.let { sqlite3_errmsg(it)?.toKString() }
            if (opened != null) sqlite3_close(opened)
            error("Unable to open SQLite database ($result): ${message.orEmpty()}")
        }
        opened
    }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try { return block() } finally { lock.unlock() }
    }

    private fun requireOk(result: Int) {
        check(result == SQLITE_OK) { message(result) }
    }

    private fun message(result: Int) = "SQLite $result: ${sqlite3_errmsg(db)?.toKString().orEmpty()}"

    private inline fun <T> statement(sql: String, args: List<Any?>, block: (CPointer<sqlite3_stmt>) -> T): T = memScoped {
        val handle = alloc<CPointerVar<sqlite3_stmt>>()
        requireOk(sqlite3_prepare_v2(db, sql, -1, handle.ptr, null))
        val stmt = checkNotNull(handle.value)
        try {
            args.forEachIndexed { index, arg -> bind(stmt, index + 1, arg) }
            block(stmt)
        } finally { sqlite3_finalize(stmt) }
    }

    private fun bind(stmt: CPointer<sqlite3_stmt>, index: Int, arg: Any?) {
        val transient = (-1L).toCPointer<CFunction<(COpaquePointer?) -> Unit>>()
        val result = when (arg) {
            null -> sqlite3_bind_null(stmt, index)
            is Long -> sqlite3_bind_int64(stmt, index, arg)
            is Int -> sqlite3_bind_int(stmt, index, arg)
            is Boolean -> sqlite3_bind_int(stmt, index, if (arg) 1 else 0)
            is Double -> sqlite3_bind_double(stmt, index, arg)
            is Float -> sqlite3_bind_double(stmt, index, arg.toDouble())
            is ByteArray -> if (arg.isEmpty()) sqlite3_bind_zeroblob(stmt, index, 0)
                else arg.usePinned { sqlite3_bind_blob(stmt, index, it.addressOf(0), arg.size, transient) }
            else -> {
                // Passing the byte count preserves embedded NULs, including in imported text.
                val value = arg.toString()
                val encoded = value.cstr
                memScoped { sqlite3_bind_text(stmt, index, encoded.getPointer(this), encoded.size - 1, transient) }
            }
        }
        requireOk(result)
    }

    private fun consume(stmt: CPointer<sqlite3_stmt>, row: () -> Unit) {
        while (true) {
            when (val result = sqlite3_step(stmt)) {
                SQLITE_ROW -> row()
                SQLITE_DONE -> return
                else -> error(message(result))
            }
        }
    }

    override fun execute(sql: String, args: List<Any?>): Int = locked {
        statement(sql, args) { consume(it) {} }
        if (sql.trimStart().startsWith("PRAGMA", ignoreCase = true)) 0 else sqlite3_changes(db)
    }

    override fun insert(sql: String, args: List<Any?>): Long = locked {
        if (execute(sql, args) == 0) -1L else sqlite3_last_insert_rowid(db)
    }

    override fun <T> query(sql: String, args: List<Any?>, map: (SqlRow) -> T): List<T> = locked {
        statement(sql, args) { stmt ->
            val row = NativeRow(stmt)
            buildList { consume(stmt) { add(map(row)) } }
        }
    }

    override fun <T> transaction(block: () -> T): T = locked {
        val outer = depth == 0
        if (outer) execute("BEGIN IMMEDIATE")
        depth++
        try {
            block().also { if (outer) execute("COMMIT") }
        } catch (e: Throwable) {
            if (outer) runCatching { execute("ROLLBACK") }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        } finally { depth-- }
    }

    override fun close() {
        locked {
            connection?.let {
                requireOk(sqlite3_close(it))
                connection = null
            }
        }
    }

    private class NativeRow(val stmt: CPointer<sqlite3_stmt>) : SqlRow {
        private fun isNull(i: Int) = sqlite3_column_type(stmt, i) == SQLITE_NULL
        override fun long(i: Int) = if (isNull(i)) null else sqlite3_column_int64(stmt, i)
        override fun double(i: Int) = if (isNull(i)) null else sqlite3_column_double(stmt, i)
        override fun string(i: Int): String? = if (isNull(i)) null else {
            val text = sqlite3_column_text(stmt, i)
            text?.reinterpret<ByteVar>()?.readBytes(sqlite3_column_bytes(stmt, i))?.decodeToString()
        }
        override fun blob(i: Int): ByteArray? = if (isNull(i)) null else {
            val bytes = sqlite3_column_blob(stmt, i)
            bytes?.readBytes(sqlite3_column_bytes(stmt, i)) ?: ByteArray(0)
        }
    }
}
