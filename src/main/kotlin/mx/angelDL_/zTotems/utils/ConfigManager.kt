package mx.angelDL_.zTotems.utils

import mx.angelDL_.zTotems.ZTotems
import org.bukkit.configuration.file.FileConfiguration
import org.bukkit.configuration.file.YamlConfiguration
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

/**
 * Utility to load/save/reload arbitrary YAML config files under plugin data folder.
 * Thread-safe for reads; writes are synchronized per-file.
 */
class ConfigManager(private val plugin: ZTotems) {

    private val configs = ConcurrentHashMap<String, FileConfiguration>()
    private val files = ConcurrentHashMap<String, File>()

    /**
     * Ensure data folder exists.
     */
    init {
        if (!plugin.dataFolder.exists()) {
            plugin.dataFolder.mkdirs()
        }
    }

    /**
     * Loads a YAML file from plugin data folder (creates empty if not exists).
     * Returns the FileConfiguration.
     *
     * fileName example: "totems.yml"
     */
    @Synchronized
    fun loadYaml(fileName: String): FileConfiguration {
        val file = files.computeIfAbsent(fileName) {
            File(plugin.dataFolder, fileName)
        }
        if (!file.exists()) {
            // try to copy from jar resource if present
            try {
                plugin.saveResource(fileName, false)
            } catch (ignored: IllegalArgumentException) {
                // resource not found in jar, create empty file
                file.parentFile?.mkdirs()
                file.createNewFile()
            }
        }
        val cfg = YamlConfiguration.loadConfiguration(file)
        configs[fileName] = cfg
        return cfg
    }

    /**
     * Get already loaded config (or load it if missing).
     */
    fun getYaml(fileName: String): FileConfiguration {
        return configs[fileName] ?: loadYaml(fileName)
    }

    /**
     * Save config to disk (synchronized).
     */
    @Synchronized
    @Throws(IOException::class)
    fun saveYaml(fileName: String) {
        val cfg = configs[fileName] ?: return
        val file = files[fileName] ?: File(plugin.dataFolder, fileName).also { files[fileName] = it }
        cfg.save(file)
    }

    /**
     * Reloads the YAML file from disk (replaces in-memory instance).
     */
    @Synchronized
    fun reloadYaml(fileName: String): FileConfiguration {
        val file = files.computeIfAbsent(fileName) { File(plugin.dataFolder, fileName) }
        val cfg = YamlConfiguration.loadConfiguration(file)
        configs[fileName] = cfg
        return cfg
    }

    /**
     * Delete cached config reference (does not delete file), useful before reload.
     */
    @Synchronized
    fun unload(fileName: String) {
        configs.remove(fileName)
        files.remove(fileName)
    }

    /**
     * Convenience: ensure a default resource is present (copy from jar if missing).
     */
    fun ensureDefaultResource(resourcePath: String) {
        val dest = File(plugin.dataFolder, resourcePath)
        if (!dest.exists()) {
            try {
                plugin.saveResource(resourcePath, false)
            } catch (e: IllegalArgumentException) {
                // resource not packaged - ignore
            }
        }
    }
}