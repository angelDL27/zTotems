package mx.angelDL_.zTotems

import mx.angelDL_.zTotems.totem.loader.TotemLoader
import mx.angelDL_.zTotems.totem.cacheManager.CacheManager
import mx.angelDL_.zTotems.totem.data.FollowParams
import mx.angelDL_.zTotems.totem.service.TotemService
import mx.angelDL_.zTotems.utils.sql.SqliteConnector
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.plugin.java.JavaPlugin

/**
 * Main plugin class for zTotems.
 */
class ZTotems : JavaPlugin(), Listener {
    lateinit var sqlite: SqliteConnector
        private set

    private lateinit var cacheManager: CacheManager
    private lateinit var totemLoader: TotemLoader
    lateinit var totemService: TotemService
        private set

    override fun onEnable() {
        // 1) Init DB connector
        sqlite = SqliteConnector(this)
        try {
            sqlite.init()
            sqlite.createSchemaIfNeeded()
            logger.info("zTotems: SQLite initialized (file=${dataFolder.resolve("totems.db")})")
        } catch (ex: Exception) {
            logger.severe("zTotems: Failed to initialize SQLite: ${ex.message}")
        }

        // 2) Init Cache and Loader then load totems.yml into cache
        cacheManager = CacheManager()
        totemLoader = TotemLoader(this, cacheManager)
        try {
            val loaded = totemLoader.loadAndCache()
            logger.info("zTotems: loaded $loaded totems into cache")
        } catch (ex: Exception) {
            logger.severe("zTotems: Failed to load totems.yml: ${ex.message}")
        }

        // 3) Init TotemService with a default global FollowParams
        val globalFollow = FollowParams(offsetX = 0.0, offsetY = 0.6, friction = 0.10, gravity = 0.02)
        totemService = TotemService(this, cacheManager, sqlite, totemLoader, globalFollow)

        // 4) Register events and commands
        server.pluginManager.registerEvents(this, this)

        val cmd = getCommand("totem")
        if (cmd != null) {
            val executor = mx.angelDL_.zTotems.command.TotemCommand(this, totemService)
            cmd.setExecutor(executor)
            cmd.tabCompleter = executor
        } else {
            logger.warning("Command 'totem' not found in plugin.yml")
        }

        logger.info("zTotems enabled")
    }

    override fun onDisable() {
        // Deactivate visuals and clear caches
        try {
            totemService.clearAllActive()
        } catch (ex: Exception) {
            logger.warning("zTotems: error clearing active visuals: ${ex.message}")
        }

        // Close DB
        try {
            sqlite.close()
        } catch (ex: Exception) {
            logger.warning("zTotems: error closing DB: ${ex.message}")
        }
    }

    @EventHandler
    fun onPlayerJoin(event: PlayerJoinEvent) {
        val player = event.player
        totemService.loadPlayerFromDb(player).exceptionally { ex ->
            logger.warning("Error loading totem for ${player.name}: ${ex.message}")
            null
        }
    }
}
