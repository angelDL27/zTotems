package mx.angelDL_.zTotems.totem.cacheManager

import mx.angelDL_.zTotems.totem.data.TotemData

class CacheManager {
    fun addTotem(totemData: TotemData){
        TotemCache.add(totemData)
    }
    fun removeTotem(id: Int){
        TotemCache.remove(id)
    }
    fun getTotem(id: Int): TotemData?{
        return TotemCache.get(id)
    }
    fun getAllTotem(): Collection<TotemData> {
        return TotemCache.getAll()
    }
    fun clear() { TotemCache.clear() }
}
