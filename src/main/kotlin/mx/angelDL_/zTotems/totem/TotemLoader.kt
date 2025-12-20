package mx.angelDL_.zTotems.totem

import mx.angelDL_.zTotems.totem.data.FollowParams
import mx.angelDL_.zTotems.totem.data.TotemConfig
import mx.angelDL_.zTotems.totem.data.TotemData
import mx.angelDL_.zTotems.utils.ConfigManager
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.configuration.file.FileConfiguration
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.SkullMeta
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.util.Base64
import java.util.UUID

/**
 * TotemLoader: loads totems.yml using a ConfigManager and builds TotemConfig.
 *
 * Behavior:
 * - Global follow params are read from root.followParams (offsetX, offsetY, friction, gravity).
 * - Each totem entry must include: id, displayName, texture (optional), lore, glow (bool), spawnRadius.
 * - For each totem we build an ItemStack (PLAYER_HEAD) and set displayName + lore + optional glow and texture.
 * - The resulting TotemData.item contains the ready-to-use ItemStack for giving to players or displaying in GUIs.
 */
class TotemLoader(private val configManager: ConfigManager) {

    /**
     * Load configuration file and return TotemConfig (global follow params + totems map).
     * Default filename: "totems.yml".
     */
    fun loadConfig(fileName: String = "totems.yml"): TotemConfig {
        val cfg: FileConfiguration = configManager.getYaml(fileName)

        // Parse global follow params (simplified)
        val fpSec = cfg.getConfigurationSection("followParams")
        val globalFollow = if (fpSec != null) {
            FollowParams(
                offsetX = fpSec.getDouble("offsetX", 0.0),
                offsetY = fpSec.getDouble("offsetY", 0.6),
                friction = fpSec.getDouble("friction", 0.10),
                gravity = fpSec.getDouble("gravity", 0.02)
            )
        } else {
            FollowParams() // defaults
        }

        val totems = mutableMapOf<Int, TotemData>()

        // Support list-style YAML: totems: [ {id:..}, {id:..} ]
        val rawList = cfg.getList("totems")
        if (rawList != null && rawList.isNotEmpty()) {
            // iterate by index using section path
            val count = rawList.size
            for (i in 0 until count) {
                val path = "totems.$i"
                val node = cfg.getConfigurationSection(path) ?: continue
                parseTotem(node, cfg, totems, globalFollow)
            }
        } else {
            // fallback: totems as mapping of sections
            val sec = cfg.getConfigurationSection("totems")
            if (sec != null) {
                for (key in sec.getKeys(false)) {
                    val node = sec.getConfigurationSection(key) ?: continue
                    parseTotem(node, cfg, totems, globalFollow)
                }
            }
        }

        return TotemConfig(globalFollow, totems.toMap())
    }

    private fun parseTotem(node: org.bukkit.configuration.ConfigurationSection, cfg: FileConfiguration, dest: MutableMap<Int, TotemData>, globalFollow: FollowParams) {
        val id = node.getInt("id", -1)
        if (id < 0) {
            Bukkit.getLogger().warning("Skipped totem with invalid id in section ${node.name}")
            return
        }

        val displayName = node.getString("displayName") ?: node.getString("name") ?: "Totem#$id"
        val texture = node.getString("texture") // may be null
        val lore = node.getStringList("lore")
        val glow = node.getBoolean("glow", false)
        val spawnRadius = node.getDouble("spawnRadius", 16.0)

        // optional per-totem follow overrides (still supported if present)
        val fpNode = node.getConfigurationSection("followParams")
        val followOverride = if (fpNode != null) {
            FollowParams(
                offsetX = fpNode.getDouble("offsetX", globalFollow.offsetX),
                offsetY = fpNode.getDouble("offsetY", globalFollow.offsetY),
                friction = fpNode.getDouble("friction", globalFollow.friction),
                gravity = fpNode.getDouble("gravity", globalFollow.gravity)
            )
        } else {
            null
        }

        // Build the ItemStack (always PLAYER_HEAD as requested)
        val item = ItemStack(Material.PLAYER_HEAD, 1)
        val meta = item.itemMeta as? SkullMeta
        if (meta != null) {
            meta.setDisplayName(displayName)
            meta.lore = lore
            if (glow) {
                try {
                    meta.addEnchant(org.bukkit.enchantments.Enchantment.UNBREAKING, 1, true)
                    meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ENCHANTS)
                } catch (ignored: Exception) { }
            }
            // Apply texture if provided
            if (!texture.isNullOrBlank()) {
                applyTextureToSkull(item, texture)
            }
            item.itemMeta = meta
        }

        val totem = TotemData(id, displayName, texture, lore, glow, spawnRadius, item, followOverride)
        dest[id] = totem
    }

    /**
     * Apply a Mojang texture URL to a Player Head ItemStack using reflection.
     * Works at runtime if authlib is available; otherwise logs and leaves the head default.
     */
    private fun applyTextureToSkull(item: ItemStack, textureUrl: String) {
        val meta = item.itemMeta
        if (meta !is SkullMeta) return
        val json = """{"textures":{"SKIN":{"url":"$textureUrl"}}}"""
        val encoded = Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))
        try {
            val gpClass = Class.forName("com.mojang.authlib.GameProfile")
            val propClass = Class.forName("com.mojang.authlib.properties.Property")
            val gpCtor: Constructor<*> = gpClass.getConstructor(java.util.UUID::class.java, String::class.java)
            val profile = gpCtor.newInstance(UUID.randomUUID(), null)
            val propCtor: Constructor<*> = propClass.getConstructor(String::class.java, String::class.java)
            val prop = propCtor.newInstance("textures", encoded)
            val getProps: Method = gpClass.getMethod("getProperties")
            val props = getProps.invoke(profile)
            try {
                val put = props::class.java.getMethod("put", Any::class.java, Any::class.java)
                put.invoke(props, "textures", prop)
            } catch (_: NoSuchMethodException) {
                // some implementations use Multimap - above often works; ignore if not
            }
            try {
                val setOwner = meta.javaClass.getMethod("setOwnerProfile", gpClass)
                setOwner.invoke(meta, profile)
            } catch (noMethod: NoSuchMethodException) {
                val field = meta.javaClass.getDeclaredField("profile")
                field.isAccessible = true
                field.set(meta, profile)
            }
            item.itemMeta = meta
        } catch (cnfe: ClassNotFoundException) {
            Bukkit.getLogger().warning("authlib/GameProfile not found at runtime; skull texture won't be applied.")
        } catch (e: Exception) {
            Bukkit.getLogger().warning("Failed to apply skull texture for totem: ${e.message}")
        }
    }
}