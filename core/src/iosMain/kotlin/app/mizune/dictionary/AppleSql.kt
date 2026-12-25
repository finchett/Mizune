package app.mizune.dictionary

import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver

/** One connection, confined to the study actor. */
internal class AppleSql(path: String) : Sql {
    private val connection = BundledSQLiteDriver().open(path)

    private fun SQLiteStatement.bind(args: Array<out Any?>) {
        args.forEachIndexed { i, value ->
            when (value) {
                null -> bindNull(i + 1)
                is String -> bindText(i + 1, value)
                is Long -> bindLong(i + 1, value)
                is Int -> bindLong(i + 1, value.toLong())
                else -> error("Unexpected dictionary argument")
            }
        }
    }

    override fun prepare(sql: String): Sql.Prepared = object : Sql.Prepared {
        private val statement = connection.prepare(sql)
        override fun execute(vararg args: Any?) {
            statement.reset()
            statement.bind(args)
            statement.step()
        }
        override fun close() = statement.close()
    }

    override fun execute(sql: String, vararg args: Any?) = prepare(sql).use { it.execute(*args) }

    override fun insert(sql: String, vararg args: Any?): Long {
        execute(sql, *args)
        return query("SELECT last_insert_rowid()") { it.long(0) }.single()
    }

    override fun <T> query(sql: String, vararg args: Any?, map: (Sql.Row) -> T): List<T> =
        connection.prepare(sql).use { statement ->
            statement.bind(args)
            val row = object : Sql.Row {
                override fun long(index: Int) = statement.getLong(index)
                override fun int(index: Int) = long(index).toInt()
                override fun string(index: Int) = statement.getText(index)
            }
            buildList { while (statement.step()) add(map(row)) }
        }

    override fun <T> transaction(block: () -> T): T {
        execute("BEGIN")
        try {
            val result = block()
            execute("COMMIT")
            return result
        } catch (e: Throwable) {
            execute("ROLLBACK")
            throw e
        }
    }
}
