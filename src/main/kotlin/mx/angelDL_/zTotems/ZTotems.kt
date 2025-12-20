package mx.angelDL_.zTotems

import mx.angelDL_.zTotems.totem.TotemLoader
import mx.angelDL_.zTotems.totem.cacheManager.CacheManager
import mx.angelDL_.zTotems.utils.sql.SqliteConnector
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.plugin.java.JavaPlugin

/**
 * Main plugin class for zTotems.
 *
 * Responsibilities performed here:
 * - initialize SQLite (to file <plugin.dataFolder>/totems.db)
 * - create DB schema if needed
 * - initialize CacheManager and TotemLoader and load totems.yml into cache
 * - register a minimal /totem give <id> command (declared in plugin.yml)
 * - register a player join listener that checks DB for equipped totem
 *
 * Adjust and extend with your TotemEntityManager, commands, permissions and GUI as needed.
 */
class ZTotems : JavaPlugin(), Listener {
    lateinit var sqlite: SqliteConnector
        private set

    private lateinit var cacheManager: CacheManager
    private lateinit var totemLoader: TotemLoader

    override fun onEnable() {
        // Initialize DB connector
        try {
            sqlite = SqliteConnector(this)
            sqlite.init()
            sqlite.createSchemaIfNeeded()
            logger.info("zTotems: SQLite initialized (file=${dataFolder.resolve("totems.db")})")
        } catch (ex: Exception) {
            logger.severe("zTotems: Failed to initialize SQLite: ${ex.message}")
            // if DB is critical for plugin, you could disable plugin here:
            // server.pluginManager.disablePlugin(this)
        }

        // Initialize cache manager and loader, load totems.yml
        cacheManager = CacheManager()
        totemLoader = TotemLoader(this, cacheManager)
        try {
            val loaded = totemLoader.loadAndCache()
            logger.info("zTotems: loaded $loaded totems into cache")
        } catch (ex: Exception) {
            logger.severe("zTotems: Failed to load totems.yml: ${ex.message}")
        }

        // Register events
        server.pluginManager.registerEvents(this, this)

        // Register a simple command handler for "/totem give <id>"
        // Make sure you declare the command in plugin.yml
        this.getCommand("totem")?.setExecutor { sender, _, _, args ->
            handleTotemCommand(sender, args)
        }
    }

    override fun onDisable() {
        try {
            if (::sqlite.isInitialized) sqlite.close()
        } catch (ex: Exception) {
            logger.warning("zTotems: Error closing SQLite: ${ex.message}")
        }
    }

    /**
     * Example command handling for `/totem give <id>`.
     * Only minimal validation here; expand with permissions and subcommands.
     */
    private fun handleTotemCommand(sender: CommandSender, args: Array<out String>): Boolean {
        if (sender !is Player) {
            sender.sendMessage("Only players can use this command.")
            return true
        }

        if (args.isEmpty()) {
            sender.sendMessage("Usage: /totem give <id>")
            return true
        }

        when (args[0].lowercase()) {
            "give" -> {
                val id = args.getOrNull(1)?.toIntOrNull()
                if (id == null) {
                    sender.sendMessage("Invalid totem id.")
                    return true
                }
                val totem = cacheManager.getTotem(id)
                if (totem == null) {
                    sender.sendMessage("No totem found with id $id")
                    return true
                }
                // give a clone of the cached ItemStack
                sender.inventory.addItem(totem.item.clone())
                sender.sendMessage("You received totem: ${totem.displayName}")
                return true
            }
            "reload" -> {
                if (!sender.hasPermission("ztotems.reload")) {
                    sender.sendMessage("You don't have permission.")
                    return true
                }
                try {
                    val reloaded = totemLoader.loadAndCache()
                    sender.sendMessage("Reloaded $reloaded totems.")
                } catch (ex: Exception) {
                    sender.sendMessage("Failed to reload totems: ${ex.message}")
                }
                return true
            }
            else -> {
                sender.sendMessage("Unknown subcommand. Usage: /totem give <id>")
                return true
            }
        }
    }

    /**
     * On player join, check DB asynchronously whether the player has a totem equipped.
     * If they do, notify them and (optionally) spawn the visual totem via your TotemEntityManager.
     */
    @EventHandler
    fun onPlayerJoin(event: PlayerJoinEvent) {
        val player = event.player
        sqlite.getPlayerTotemAsync(player.uniqueId).thenAccept { rec ->
            if (rec != null) {
                val totem = cacheManager.getTotem(rec.totemId)
                if (totem != null) {
                    // Bukkit API calls must be on the main thread
                    server.scheduler.runTask(this) {
                        ->
                        player.sendMessage("You have equipped totem: ${totem.displayName}")
                        // TODO: spawn visual totem for the player using your TotemEntityManager:
                        // totemEntityManager.spawnForOwner(player, totem, localId = 0)
                    }
                } else {
                    server.scheduler.runTask(this) {
                        ->
                        player.sendMessage("You had a totem equipped (id=${rec.totemId}) but it is not loaded on the server.")
                    }
                }
            }
        }.exceptionally { ex ->
            logger.warning("zTotems: error checking player totem for ${player.name}: ${ex.message}")
            null
        }
    }
}