package mx.angelDL_.zTotems

import mx.angelDL_.zTotems.utils.sql.SqliteConnector
import org.bukkit.plugin.java.JavaPlugin

class ZTotems : JavaPlugin() {
    lateinit var sqlite: SqliteConnector
    override fun onEnable() {
        sqlite = SqliteConnector()
    }

    override fun onDisable() {
        // Plugin shutdown logic
    }
}
