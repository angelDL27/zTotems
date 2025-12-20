package mx.angelDL_.zTotems.totem.cacheManager

import mx.angelDL_.zTotems.totem.data.TotemData
import java.util.concurrent.ConcurrentHashMap

object TotemCache {
    private val cache = ConcurrentHashMap<Int, TotemData>()

    fun add(t: TotemData) { cache[t.id] = t }
    fun remove(id: Int) { cache.remove(id) }
    fun get(id: Int): TotemData? = cache[id]
    fun getAll(): Collection<TotemData> = cache.values.toList()
    fun clear() = cache.clear()
}
