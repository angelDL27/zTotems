package mx.angelDL_.zTotems.totem

import mx.angelDL_.zTotems.totem.cacheManager.CacheManager
import mx.angelDL_.zTotems.totem.data.FollowParams
import mx.angelDL_.zTotems.totem.data.TotemData
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.configuration.file.FileConfiguration
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.enchantments.Enchantment
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.SkullMeta
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.util.Base64
import java.util.UUID

/**
 * TotemLoader: lee el totems.yml (formato acordado) y construye TotemData para cada entrada.
 * Cada TotemData se añade al CacheManager mediante addTotem(...)
 *
 * Uso:
 *   val loader = TotemLoader(plugin, CacheManager())
 *   loader.loadAndCache() // carga totems.yml desde plugin.dataFolder
 */
class TotemLoader(
    private val plugin: JavaPlugin,
    private val cacheManager: CacheManager,
    private val fileName: String = "totems.yml"
) {

    /**
     * Carga el YAML y añade todos los totems al cacheManager.
     * Devuelve la cantidad de totems cargados.
     */
    fun loadAndCache(): Int {
        val cfgFile = File(plugin.dataFolder, fileName)
        if (!cfgFile.exists()) {
            // if not present, try to copy default resource if available
            try {
                plugin.saveResource(fileName, false)
            } catch (_: IllegalArgumentException) {
                // no default resource packaged - create empty file
                cfgFile.parentFile?.mkdirs()
                cfgFile.createNewFile()
            }
        }

        val cfg: FileConfiguration = YamlConfiguration.loadConfiguration(cfgFile)

        // Parse global follow params (only offsetX, offsetY, friction, gravity)
        val fpSection = cfg.getConfigurationSection("followParams")
        val globalFollow = if (fpSection != null) {
            FollowParams(
                offsetX = fpSection.getDouble("offsetX", 0.0),
                offsetY = fpSection.getDouble("offsetY", 0.6),
                friction = fpSection.getDouble("friction", 0.10),
                gravity = fpSection.getDouble("gravity", 0.02)
            )
        } else {
            FollowParams() // defaults
        }

        // Read totems list (expecting a YAML sequence under "totems")
        val mapList = cfg.getMapList("totems")
        var loaded = 0
        if (mapList.isNotEmpty()) {
            for (entry in mapList) {
                try {
                    val idAny = entry["id"]
                    val id = when (idAny) {
                        is Number -> idAny.toInt()
                        is String -> idAny.toIntOrNull() ?: -1
                        else -> -1
                    }
                    if (id <= 0) {
                        Bukkit.getLogger().warning("Totem entry with invalid id: $idAny - skipping")
                        continue
                    }

                    val displayName = (entry["displayName"] ?: entry["name"] ?: "Totem#$id").toString()
                    val texture = (entry["texture"] as? String)
                    val loreList = (entry["lore"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
                    val glow = (entry["glow"] as? Boolean) ?: false
                    val spawnRadius = (entry["spawnRadius"] as? Number)?.toDouble() ?: 16.0

                    // Optional per-totem follow override (same keys: offsetX, offsetY, friction, gravity)
                    val followOverride = if (entry.containsKey("followParams")) {
                        val fp = entry["followParams"]
                        if (fp is Map<*, *>) {
                            FollowParams(
                                offsetX = (fp["offsetX"] as? Number)?.toDouble() ?: globalFollow.offsetX,
                                offsetY = (fp["offsetY"] as? Number)?.toDouble() ?: globalFollow.offsetY,
                                friction = (fp["friction"] as? Number)?.toDouble() ?: globalFollow.friction,
                                gravity = (fp["gravity"] as? Number)?.toDouble() ?: globalFollow.gravity
                            )
                        } else null
                    } else null

                    // Build ItemStack: always a PLAYER_HEAD with displayName and lore, apply glow and texture if present
                    val item = ItemStack(Material.PLAYER_HEAD, 1)
                    val meta = item.itemMeta as? SkullMeta
                    if (meta != null) {
                        meta.setDisplayName(displayName)
                        meta.lore = loreList
                        if (glow) {
                            try {
                                meta.addEnchant(Enchantment.UNBREAKING, 1, true)
                                meta.addItemFlags(ItemFlag.HIDE_ENCHANTS)
                            } catch (_: Exception) {}
                        }
                        if (!texture.isNullOrBlank()) {
                            applyTextureToSkull(item, texture)
                        }
                        item.itemMeta = meta
                    }

                    val totem = TotemData(
                        id = id,
                        displayName = displayName,
                        textureUrl = texture,
                        lore = loreList,
                        glow = glow,
                        spawnRadius = spawnRadius,
                        item = item,
                        followOverride = followOverride
                    )

                    cacheManager.addTotem(totem)
                    loaded++
                } catch (ex: Exception) {
                    Bukkit.getLogger().warning("Failed to parse a totem entry: ${ex.message}")
                }
            }
        } else {
            // Fallback if "totems" is a configuration section instead of list
            val sec = cfg.getConfigurationSection("totems")
            if (sec != null) {
                for (key in sec.getKeys(false)) {
                    val node = sec.getConfigurationSection(key) ?: continue
                    // Convert node into a Map and reuse parsing (simple)
                    val map = node.getValues(false)
                    val entry = HashMap<String, Any?>()
                    entry.putAll(map)
                    // ensure id presence if key is numeric or node contains id
                    if (!entry.containsKey("id")) {
                        val maybeInt = key.toIntOrNull()
                        if (maybeInt != null) entry["id"] = maybeInt
                    }
                    // reuse same parsing approach by wrapping single-entry list
                    try {
                        // minimal duplication of above logic for section parsing
                        val idAny = entry["id"]
                        val id = when (idAny) {
                            is Number -> idAny.toInt()
                            is String -> idAny.toIntOrNull() ?: -1
                            else -> -1
                        }
                        if (id <= 0) {
                            Bukkit.getLogger().warning("Totem section $key has invalid id, skipping")
                            continue
                        }
                        val displayName = (entry["displayName"] ?: entry["name"] ?: "Totem#$id").toString()
                        val texture = (entry["texture"] as? String)
                        val loreList = (entry["lore"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
                        val glow = (entry["glow"] as? Boolean) ?: false
                        val spawnRadius = (entry["spawnRadius"] as? Number)?.toDouble() ?: 16.0

                        val followOverride = if (entry.containsKey("followParams")) {
                            val fp = entry["followParams"]
                            if (fp is Map<*, *>) {
                                FollowParams(
                                    offsetX = (fp["offsetX"] as? Number)?.toDouble() ?: globalFollow.offsetX,
                                    offsetY = (fp["offsetY"] as? Number)?.toDouble() ?: globalFollow.offsetY,
                                    friction = (fp["friction"] as? Number)?.toDouble() ?: globalFollow.friction,
                                    gravity = (fp["gravity"] as? Number)?.toDouble() ?: globalFollow.gravity
                                )
                            } else null
                        } else null

                        val item = ItemStack(Material.PLAYER_HEAD, 1)
                        val meta = item.itemMeta as? SkullMeta
                        if (meta != null) {
                            meta.setDisplayName(displayName)
                            meta.lore = loreList
                            if (glow) {
                                try {
                                    meta.addEnchant(Enchantment.UNBREAKING, 1, true)
                                    meta.addItemFlags(ItemFlag.HIDE_ENCHANTS)
                                } catch (_: Exception) {}
                            }
                            if (!texture.isNullOrBlank()) {
                                applyTextureToSkull(item, texture)
                            }
                            item.itemMeta = meta
                        }

                        val totem = TotemData(
                            id = id,
                            displayName = displayName,
                            textureUrl = texture,
                            lore = loreList,
                            glow = glow,
                            spawnRadius = spawnRadius,
                            item = item,
                            followOverride = followOverride
                        )

                        cacheManager.addTotem(totem)
                        loaded++
                    } catch (ex: Exception) {
                        Bukkit.getLogger().warning("Failed to parse totem section $key: ${ex.message}")
                    }
                }
            }
        }

        Bukkit.getLogger().info("TotemLoader: loaded $loaded totems into cache from $fileName (global follow: $globalFollow)")
        return loaded
    }

    /**
     * Apply Mojang texture to a Player Head ItemStack using reflection (GameProfile).
     * Best-effort: if authlib not present at runtime, logs and leaves head default.
     */
    private fun applyTextureToSkull(item: ItemStack, textureUrl: String) {
        val meta = item.itemMeta
        if (meta !is SkullMeta) return
        val json = """{"textures":{"SKIN":{"url":"$textureUrl"}}}"""
        val encoded = Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))
        try {
            val gpClass = Class.forName("com.mojang.authlib.GameProfile")
            val propClass = Class.forName("com.mojang.authlib.properties.Property")
            val gpCtor: Constructor<*> = gpClass.getConstructor(UUID::class.java, String::class.java)
            val profile = gpCtor.newInstance(UUID.randomUUID(), null)
            val propCtor: Constructor<*> = propClass.getConstructor(String::class.java, String::class.java)
            val prop = propCtor.newInstance("textures", encoded)
            val getProps: Method = gpClass.getMethod("getProperties")
            val props = getProps.invoke(profile)
            try {
                val put = props::class.java.getMethod("put", Any::class.java, Any::class.java)
                put.invoke(props, "textures", prop)
            } catch (_: NoSuchMethodException) {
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
            Bukkit.getLogger().warning("TotemLoader: authlib not found at runtime; skull texture won't be applied.")
        } catch (e: Exception) {
            Bukkit.getLogger().warning("TotemLoader: Failed to apply skull texture: ${e.message}")
        }
    }
}