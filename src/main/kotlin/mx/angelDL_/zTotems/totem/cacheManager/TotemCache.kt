package mx.angelDL_.zTotems.totem.cacheManager

import mx.angelDL_.zTotems.totem.data.TotemData
import java.util.concurrent.ConcurrentHashMap

object TotemCache {
    private val cache = ConcurrentHashMap<Int, TotemData>()

    fun add(totemData: TotemData) {
        if (totemData == null) return
        cache.put(totemData.id, totemData)
    }
    fun get(id: Int): TotemData?{
        if(!exist(id)) return null
        return cache.get(id)
    }
    fun remove(id: Int){
        if(!exist(id)) return
        cache.remove(id)
    }
    fun exist(id: Int): Boolean{
        return cache.contains(id)
    }
    fun getAll(): Collection<TotemData>{
        return cache.values.toList()
    }
}
