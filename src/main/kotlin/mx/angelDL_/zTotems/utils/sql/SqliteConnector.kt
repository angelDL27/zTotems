package mx.angelDL_.zTotems.utils.sql

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import mx.angelDL_.zTotems.ZTotems
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.sql.Connection
import java.sql.SQLException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import javax.sql.DataSource

/**
 * SQLite connector using HikariCP.
 *
 * Simplified constructor: only requires the plugin; database filename is fixed to "totems.db"
 *
 * Usage:
 *  val connector = SqliteConnector(plugin)
 *  connector.init()
 *  connector.createSchemaIfNeeded()
 *  // use async methods: getPlayerTotemAsync / setPlayerTotemAsync / removePlayerTotemAsync
 *  connector.close() // on disable
 */
class SqliteConnector(private val plugin: ZTotems) {

    private lateinit var ds: HikariDataSource
    private val poolName = "TotemsSQLitePool"

    /**
     * Simple data holder for player totem records.
     * If you already have this class elsewhere, remove this definition and use yours.
     */
    data class PlayerTotemRecord(val playerUuid: UUID, val totemId: Int, val equippedAt: Long)

    private val dbFile: File
        get() = File(plugin.dataFolder, "totems.db")

    /**
     * Initialize HikariCP datasource for SQLite.
     * Call on plugin enable (main thread is OK).
     */
    fun init() {
        if (!plugin.dataFolder.exists()) plugin.dataFolder.mkdirs()
        // ensure directory exists and file
        if (!dbFile.parentFile.exists()) dbFile.parentFile.mkdirs()
        if (!dbFile.exists()) dbFile.createNewFile()

        val config = HikariConfig().apply {
            jdbcUrl = "jdbc:sqlite:${dbFile.absolutePath}"
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 3
            minimumIdle = 1
            connectionTestQuery = "SELECT 1"
            isAutoCommit = false
            poolName = this@SqliteConnector.poolName
            // Note: some properties are driver-specific; keep minimal config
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
     * Call once during init (can be executed on the main thread).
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
                // execute statements separately to avoid driver limitations
                val parts = sql.split(";").map { it.trim() }.filter { it.isNotEmpty() }
                for (part in parts) {
                    stmt.execute(part)
                }
            }
            conn.commit()
        }
    }

    private fun getConnection(): Connection = ds.connection

    // ------------------------------- ASYNC DB OPERATIONS (CompletableFuture) -------------------------------

    /**
     * Get player's totem record asynchronously.
     */
    fun getPlayerTotemAsync(playerUuid: UUID): CompletableFuture<PlayerTotemRecord?> {
        val future = CompletableFuture<PlayerTotemRecord?>()
        plugin.server.scheduler.runTaskAsynchronously(plugin) {
            ->
            try {
                val sql = "SELECT totem_id, equipped_at FROM players_totems WHERE player_uuid = ? LIMIT 1"
                getConnection().use { conn ->
                    conn.prepareStatement(sql).use { ps ->
                        ps.setString(1, playerUuid.toString())
                        ps.executeQuery().use { rs ->
                            if (rs.next()) {
                                val id = rs.getInt("totem_id")
                                val ts = rs.getLong("equipped_at")
                                future.complete(PlayerTotemRecord(playerUuid, id, ts))
                            } else {
                                future.complete(null)
                            }
                        }
                    }
                }
            } catch (ex: Exception) {
                future.completeExceptionally(ex)
            }
        }
        return future
    }

    /**
     * Set player's totem (insert or update) asynchronously.
     */
    fun setPlayerTotemAsync(playerUuid: UUID, totemId: Int): CompletableFuture<Void> {
        val future = CompletableFuture<Void>()
        plugin.server.scheduler.runTaskAsynchronously(plugin) {
            ->
            try {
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
                future.complete(null)
            } catch (ex: Exception) {
                future.completeExceptionally(ex)
            }
        }
        return future
    }

    /**
     * Remove player's totem record asynchronously.
     */
    fun removePlayerTotemAsync(playerUuid: UUID): CompletableFuture<Void> {
        val future = CompletableFuture<Void>()
        plugin.server.scheduler.runTaskAsynchronously(plugin) {
            ->
            try {
                val sql = "DELETE FROM players_totems WHERE player_uuid = ?"
                getConnection().use { conn ->
                    conn.prepareStatement(sql).use { ps ->
                        ps.setString(1, playerUuid.toString())
                        ps.executeUpdate()
                    }
                    conn.commit()
                }
                future.complete(null)
            } catch (ex: Exception) {
                future.completeExceptionally(ex)
            }
        }
        return future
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