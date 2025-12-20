package mx.angelDL_.zTotems.totem.data

import org.bukkit.inventory.ItemStack


/**
 * TotemData represents a single totem loaded into memory.
 *
 * - id: unique int
 * - displayName: used for the item display name and UI
 * - textureUrl: optional Mojang texture url for the head
 * - lore: list of strings shown in item
 * - glow: whether the item should visually glow
 * - spawnRadius: radius in blocks in which the visual totem is visible
 * - item: prepared ItemStack (PLAYER_HEAD) ready to give/show (built at load time)
 * - followOverride: optional per-totem override of FollowParams (if present, used instead of global)
 */
data class TotemData(
    val id: Int,
    val displayName: String,
    val textureUrl: String?,
    val lore: List<String>,
    val glow: Boolean,
    val spawnRadius: Double,
    val item: ItemStack,
    val followOverride: FollowParams? = null
)
/**
 * Simplified FollowParams (global, shared by default).
 * Only contains the 4 parameters you requested.
 */
data class FollowParams(
    val offsetX: Double = 0.0,
    val offsetY: Double = 0.6,
    val friction: Double = 0.10,
    val gravity: Double = 0.02
)

/**
 * TotemConfig holds the global follow params and the map of loaded totems.
 */
data class TotemConfig(
    val globalFollow: FollowParams,
    val totems: Map<Int, TotemData>
)