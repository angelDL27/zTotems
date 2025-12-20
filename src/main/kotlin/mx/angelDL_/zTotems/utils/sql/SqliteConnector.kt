package mx.angelDL_.zTotems.utils.sql

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

/**
 * SQLite connector using HikariCP.
 *
 * Requires dependency:
 *  - com.zaxxer:HikariCP
 *  - org.xerial:sqlite-jdbc
 *
 * Example usage:
 *  val db = SqliteConnector(plugin.dataFolder.resolve("playersTotems.db"))
 *  db.init()
 *  db.createSchemaIfNeeded()
 *  // use suspend functions for DB access
 */
class SqliteConnector(private val dbFile: File) {

    private lateinit var ds: HikariDataSource
    private val poolName = "TotemsSQLitePool"

    /**
     * Initialize HikariCP datasource for SQLite.
     * Call on plugin enable (main thread is OK).
     */
    fun init() {
        if (!dbFile.parentFile.exists()) dbFile.parentFile.mkdirs()
        // ensure file exists
        if (!dbFile.exists()) dbFile.createNewFile()

        val config = HikariConfig().apply {
            jdbcUrl = "jdbc:sqlite:${dbFile.absolutePath}"
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 3
            minimumIdle = 1
            connectionTestQuery = "SELECT 1"
            isAutoCommit = false
            poolName = this@SqliteConnector.poolName
            // recommended SQLite pragmas
            addDataSourceProperty("journal_mode", "WAL")
            addDataSourceProperty("synchronous", "NORMAL")
        }
        ds = HikariDataSource(config)
    }

    /**
     * Return datasource (if needed externally).
     */
    fun getDataSource(): DataSource = ds

    /**
     * Close pool on plugin disable.
     */
    fun close() {
        if (::ds.isInitialized) {
            try {
                ds.close()
            } catch (ignored: Exception) {
            }
        }
    }

    /**
     * Create required schema if missing.
     * Call once during init.
     */
    fun createSchemaIfNeeded() {
        val sql = """
            CREATE TABLE IF NOT EXISTS players_totems (
              player_uuid TEXT PRIMARY KEY NOT NULL,
              totem_id INTEGER NOT NULL,
              equipped_at INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_players_totems_totem ON players_totems(totem_id);
        """.trimIndent()
        getConnection().use { conn ->
            conn.createStatement().use { stmt ->
                // SQLite JDBC does not support multiple statements in one execute on some drivers;
                // execute separately
                val parts = sql.split(";").map { it.trim() }.filter { it.isNotEmpty() }
                for (part in parts) {
                    stmt.execute(part)
                }
            }
            conn.commit()
        }
    }

    private fun getConnection(): Connection = ds.connection

    // ------------------------------- SUSPEND DB OPERATIONS -------------------------------
    // These use withContext(Dispatchers.IO) to avoid blocking main thread.

    /**
     * Get player's totem record (suspend).
     */
    suspend fun getPlayerTotem(playerUuid: UUID): PlayerTotemRecord? = withContext(Dispatchers.IO) {
        val sql = "SELECT totem_id, equipped_at FROM players_totems WHERE player_uuid = ? LIMIT 1"
        getConnection().use { conn ->
            conn.prepareStatement(sql).use { ps ->
                ps.setString(1, playerUuid.toString())
                ps.executeQuery().use { rs ->
                    return@withContext if (rs.next()) {
                        val id = rs.getInt("totem_id")
                        val ts = rs.getLong("equipped_at")
                        PlayerTotemRecord(playerUuid, id, ts)
                    } else {
                        null
                    }
                }
            }
        }
    }

    /**
     * Set player's totem (insert or update).
     */
    suspend fun setPlayerTotem(playerUuid: UUID, totemId: Int) = withContext(Dispatchers.IO) {
        val now = Instant.now().toEpochMilli()
        val sql = "INSERT INTO players_totems(player_uuid, totem_id, equipped_at) VALUES(?,?,?) ON CONFLICT(player_uuid) DO UPDATE SET totem_id=excluded.totem_id, equipped_at=excluded.equipped_at"
        getConnection().use { conn ->
            conn.prepareStatement(sql).use { ps ->
                ps.setString(1, playerUuid.toString())
                ps.setInt(2, totemId)
                ps.setLong(3, now)
                ps.executeUpdate()
            }
            conn.commit()
        }
    }

    /**
     * Remove player's totem record.
     */
    suspend fun removePlayerTotem(playerUuid: UUID) = withContext(Dispatchers.IO) {
        val sql = "DELETE FROM players_totems WHERE player_uuid = ?"
        getConnection().use { conn ->
            conn.prepareStatement(sql).use { ps ->
                ps.setString(1, playerUuid.toString())
                ps.executeUpdate()
            }
            conn.commit()
        }
    }

    // ------------------------------- SYNCHRONOUS HELPERS -------------------------------

    /**
     * Synchronous helper to check if DB is reachable.
     */
    @Throws(SQLException::class)
    fun testConnection(): Boolean {
        getConnection().use { conn ->
            conn.createStatement().use { st ->
                st.executeQuery("SELECT 1").use { rs -> return rs.next() }
            }
        }
    }
}