package mx.angelDL_.zTotems.totem

import com.example.packethandlers.ClientLinkedArmorStands
import mx.angelDL_.zTotems.totem.cacheManager.CacheManager
import mx.angelDL_.zTotems.totem.data.FollowParams
import mx.angelDL_.zTotems.utils.sql.SqliteConnector
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.scheduler.BukkitTask
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * TotemService: maneja equipar/desequipar totems, spawn visual y runnable de seguimiento.
 *
 * Requiere:
 *  - CacheManager (provee TotemData y item)
 *  - SqliteConnector (async DB ops)
 *  - TotemLoader (para reload)
 *
 * Usa ClientLinkedArmorStands.spawnLinkedArmorStand/moveLinkedArmorStand/destroyLinkedArmorStand
 * para enviar packets a viewers.
 */
class TotemService(
    private val plugin: JavaPlugin,
    private val cacheManager: CacheManager,
    private val sqlite: SqliteConnector,
    private val loader: TotemLoader,
    private val globalFollow: FollowParams = FollowParams()
) {

    private data class ActiveTotem(
        val totemId: Int,
        val localId: Int,
        val entityId: Int,
        var task: BukkitTask?,
        val follow: FollowParams
    )

    // in-memory caches
    private val playerCache = ConcurrentHashMap<UUID, Int>()            // playerUuid -> totemId
    private val activeMap = ConcurrentHashMap<UUID, ActiveTotem>()     // playerUuid -> active visual

    // default localId used for visuals per player
    private val DEFAULT_LOCAL_ID = 0

    /**
     * Equip a totem for a player.
     * Persists to DB async, updates playerCache, spawns visual and starts follow runnable.
     * Returns CompletableFuture<Boolean> that completes true on success.
     */
    fun setTotem(player: Player, totemId: Int): CompletableFuture<Boolean> {
        val totem = cacheManager.getTotem(totemId)
            ?: return CompletableFuture.failedFuture(IllegalArgumentException("Totem id $totemId not found"))

        // If player already has an active totem, remove first
        activeMap[player.uniqueId]?.let { deactivateActiveFor(player.uniqueId) }

        // Persist to DB async
        return sqlite.setPlayerTotemAsync(player.uniqueId, totemId).thenApply {
            // update memory cache
            playerCache[player.uniqueId] = totemId

            // spawn visual and schedule follow on main thread
            plugin.server.scheduler.runTask(plugin) {
                ->
                try {
                    val follow = totem.followOverride ?: globalFollow
                    val entityId = ClientLinkedArmorStands.spawnLinkedArmorStand(player, player.location, totem.spawnRadius, totem.textureUrl, DEFAULT_LOCAL_ID)
                    // create repeating task to move the armor stand behind the player
                    val task = createFollowTask(plugin, player, DEFAULT_LOCAL_ID, follow)
                    val active = ActiveTotem(totemId, DEFAULT_LOCAL_ID, entityId, task, follow)
                    activeMap[player.uniqueId] = active
                } catch (ex: Exception) {
                    plugin.logger.warning("TotemService: failed to activate visual for ${player.name}: ${ex.message}")
                }
            }
            true
        }
    }

    /**
     * Remove/unequip player's totem.
     * Removes DB entry async, updates caches and deactivates visual on main thread.
     */
    fun removeTotem(player: Player): CompletableFuture<Boolean> {
        // remove in DB
        return sqlite.removePlayerTotemAsync(player.uniqueId).thenApply {
            // update caches
            playerCache.remove(player.uniqueId)
            // deactivate visual on main thread
            plugin.server.scheduler.runTask(plugin) {
                ->
                deactivateActiveFor(player.uniqueId)
            }
            true
        }
    }

    /**
     * Get player's equipped totem id from memory cache (fast) or null if not present.
     */
    fun getTotemId(player: Player): Int? = playerCache[player.uniqueId]

    /**
     * Async version: queries DB if not cached and populates playerCache.
     */
    fun getTotemIdAsync(player: Player): CompletableFuture<Int?> {
        val cached = playerCache[player.uniqueId]
        if (cached != null) return CompletableFuture.completedFuture(cached)
        val future = CompletableFuture<Int?>()
        sqlite.getPlayerTotemAsync(player.uniqueId).thenAccept { rec ->
            if (rec != null) {
                playerCache[player.uniqueId] = rec.totemId
                future.complete(rec.totemId)
            } else {
                future.complete(null)
            }
        }.exceptionally { ex ->
            future.completeExceptionally(ex)
            null
        }
        return future
    }

    /**
     * Returns a clone of the totem ItemStack from cache (or null).
     */
    fun getTotemItem(totemId: Int): ItemStack? {
        val totem = cacheManager.getTotem(totemId) ?: return null
        return totem.item.clone()
    }

    /**
     * Reload totems from YAML via loader. Clears cache entries in CacheManager before reloading.
     * After reload, respawn visuals for online players that had totems equipped.
     * Returns number loaded (as reported by loader).
     */
    fun reload(): Int {
        // clear existing totems in cache (if supported)
        val existing = cacheManager.getAllTotem()
        if (existing != null) {
            for (t in existing) {
                cacheManager.removeTotem(t.id)
            }
        }

        // reload (loader handles reading and adding to cache via CacheManager)
        val loaded = loader.loadAndCache()

        // respawn visuals for currently equipped players
        plugin.server.scheduler.runTask(plugin) {
            ->
            for ((uuid, totemId) in playerCache) {
                val player = Bukkit.getPlayer(uuid) ?: continue
                // deactivate previous visual if exists
                deactivateActiveFor(uuid)
                val totem = cacheManager.getTotem(totemId)
                if (totem == null) {
                    plugin.logger.warning("TotemService.reload: player ${player.name} had totem id=$totemId but it's not in reloaded cache")
                    continue
                }
                // spawn visual & schedule follow
                try {
                    val follow = totem.followOverride ?: globalFollow
                    val entityId = ClientLinkedArmorStands.spawnLinkedArmorStand(player, player.location, totem.spawnRadius, totem.textureUrl, DEFAULT_LOCAL_ID)
                    val task = createFollowTask(plugin, player, DEFAULT_LOCAL_ID, follow)
                    val active = ActiveTotem(totemId, DEFAULT_LOCAL_ID, entityId, task, follow)
                    activeMap[uuid] = active
                } catch (ex: Exception) {
                    plugin.logger.warning("TotemService.reload: failed to spawn visual for ${player.name}: ${ex.message}")
                }
            }
        }

        return loaded
    }

    /**
     * Load player's totem from DB into memory cache and spawn visual if present.
     * Useful on PlayerJoin.
     */
    fun loadPlayerFromDb(player: Player): CompletableFuture<Unit> {
        val future = CompletableFuture<Unit>()
        sqlite.getPlayerTotemAsync(player.uniqueId).thenAccept { rec ->
            if (rec != null) {
                playerCache[player.uniqueId] = rec.totemId
                // spawn visual on main thread
                plugin.server.scheduler.runTask(plugin) {
                    ->
                    val totem = cacheManager.getTotem(rec.totemId)
                    if (totem != null) {
                        try {
                            val follow = totem.followOverride ?: globalFollow
                            val entityId = ClientLinkedArmorStands.spawnLinkedArmorStand(player, player.location, totem.spawnRadius, totem.textureUrl, DEFAULT_LOCAL_ID)
                            val task = createFollowTask(plugin, player, DEFAULT_LOCAL_ID, follow)
                            val active = ActiveTotem(rec.totemId, DEFAULT_LOCAL_ID, entityId, task, follow)
                            activeMap[player.uniqueId] = active
                        } catch (ex: Exception) {
                            plugin.logger.warning("TotemService.loadPlayerFromDb: failed to spawn visual for ${player.name}: ${ex.message}")
                        }
                    } else {
                        plugin.logger.warning("TotemService.loadPlayerFromDb: totem id=${rec.totemId} not found in cache for player ${player.name}")
                    }
                }
            }
            future.complete(Unit)
        }.exceptionally { ex ->
            future.completeExceptionally(ex)
            null
        }
        return future
    }

    /**
     * Cancel and destroy active visual for a player UUID (internal).
     */
    private fun deactivateActiveFor(uuid: UUID) {
        val active = activeMap.remove(uuid) ?: return
        // cancel task
        try {
            active.task?.cancel()
        } catch (_: Exception) { }
        // destroy entity for associated player if online
        val player = Bukkit.getPlayer(uuid)
        if (player != null) {
            try {
                ClientLinkedArmorStands.destroyLinkedArmorStand(player, active.localId)
            } catch (ex: Exception) {
                plugin.logger.warning("TotemService: error destroying visual for ${player.name}: ${ex.message}")
            }
        }
    }

    /**
     * Create a repeating BukkitTask that moves the linked armor stand behind the player using ClientLinkedArmorStands.moveLinkedArmorStand.
     * Returns the scheduled BukkitTask.
     */
    private fun createFollowTask(plugin: JavaPlugin, player: Player, localId: Int, follow: FollowParams, intervalTicks: Long = 2L): BukkitTask {
        return plugin.server.scheduler.runTaskTimer(plugin, Runnable {
            val p = Bukkit.getPlayer(player.uniqueId)
            if (p == null || p.location.world == null) {
                // player offline - remove active
                deactivateActiveFor(player.uniqueId)
                return@Runnable
            }

            // compute forward unit vector from yaw
            val yawRad = Math.toRadians(p.location.yaw.toDouble())
            val forwardX = -Math.sin(yawRad)
            val forwardZ = Math.cos(yawRad)

            // target behind according to offsetX, offsetY
            val distBehind = follow.offsetX
            val targetX = p.location.x - forwardX * distBehind
            val targetZ = p.location.z - forwardZ * distBehind
            val targetY = p.location.y + follow.offsetY

            // Fetch current entity position (we stored center in ClientLinkedArmorStands; cannot access it directly here).
            // Instead, rely on moveLinkedArmorStand to teleport; we could keep an internal small pos cache if needed.
            // For smoothness we perform direct lerp from last known position if we had it; for simplicity, we teleport closer using friction factor.

            // Retrieve current approximate location: use player's current location as base and lerp toward target with friction
            // This keeps movement smooth-ish without reading the server-side stored center.
            val curr = p.location.clone() // approximate starting point (could be refined)
            val alpha = (1.0 - follow.friction).coerceIn(0.0, 1.0)
            val newX = curr.x + (targetX - curr.x) * alpha
            var newY = curr.y + (targetY - curr.y) * alpha
            val newZ = curr.z + (targetZ - curr.z) * alpha

            // apply simple gravity per interval
            val deltaSec = intervalTicks * 0.05
            newY -= follow.gravity * deltaSec

            val newLoc = org.bukkit.Location(curr.world, newX, newY, newZ, p.location.yaw, p.location.pitch)

            // send teleport to viewers for this entity
            try {
                ClientLinkedArmorStands.moveLinkedArmorStand(p, localId, newLoc)
            } catch (ex: Exception) {
                plugin.logger.fine("TotemService.followTask: failed moveLinkedArmorStand for ${p.name}: ${ex.message}")
            }
        }, 0L, intervalTicks)
    }

    /**
     * Shutdown helper: deactivate all active visuals and clear caches (call on plugin disable).
     */
    fun clearAllActive() {
        // copy keys to avoid concurrent modification
        val keys = activeMap.keys.toList()
        for (k in keys) {
            deactivateActiveFor(k)
        }
        playerCache.clear()
    }
}