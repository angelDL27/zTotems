package com.example.packethandlers

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.protocol.entity.data.EntityMetadataProvider
import com.github.retrooper.packetevents.protocol.item.ItemStack as PEItemStack
import com.github.retrooper.packetevents.protocol.player.ClientVersion
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes
import com.github.retrooper.packetevents.util.Vector3d
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnLivingEntity
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.SkullMeta
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.util.Base64
import java.util.Optional
import java.util.UUID
import kotlin.collections.mutableMapOf
import kotlin.random.Random

/**
 * Clase que maneja ArmorStands "cliente-only" ligados a un player (owner).
 *
 * Requisitos: PacketEvents 2.10.0 + MC 1.21.
 *
 * Nota importante:
 * - Se usan EntityData / EntityMetadataProvider (API de PacketEvents 2.10.0) para construir metadata.
 * - Para mostrar la cabeza texturizada intentamos convertir el Bukkit ItemStack a com.github.retrooper.packetevents.protocol.item.ItemStack
 *   mediante reflexión; adapta convertBukkitToPEItemStack(...) si conoces la utilidad exacta presente en tu JAR de PacketEvents.
 */
object ClientLinkedArmorStands {
    private data class LinkedEntity(
        val entityId: Int,
        val entityUUID: UUID,
        var center: Location,
        var radius: Double,
        val viewers: MutableSet<UUID>
    )

    // ownerUUID -> (localId -> LinkedEntity)
    private val linked = mutableMapOf<UUID, MutableMap<Int, LinkedEntity>>()

    /**
     * Spawnea un ArmorStand cliente-only ligado a [owner].
     * - center, radius: define el área de viewers (todos los jugadores en esa área verán la entidad).
     * - textureUrl: url de Mojang textures ("http(s)://textures.minecraft.net/texture/<hash>"), o null para no aplicar cabeza.
     * - localId: id local por owner para identificar múltiples entidades ligadas al mismo owner.
     *
     * Devuelve el entityId generado.
     */
    fun spawnLinkedArmorStand(
        owner: Player,
        center: Location,
        radius: Double,
        textureUrl: String?,
        localId: Int = 0
    ): Int {
        val world = center.world ?: throw IllegalArgumentException("center.world no puede ser null")
        val protoEntityType = EntityTypes.getByName("minecraft:armor_stand")
            ?: EntityTypes.getByName("armor_stand")
            ?: throw IllegalStateException("EntityType ARMOR_STAND no encontrado en EntityTypes")

        val entityId = Random.nextInt(1, Int.MAX_VALUE)
        val entityUUID = UUID.randomUUID()

        // Preparar PE head (si aplica) - convertimos una vez y la reusamos en el provider
        val peHead: PEItemStack? = if (!textureUrl.isNullOrBlank()) {
            val head = createBukkitSkullWithTexture(textureUrl)
            convertBukkitToPEItemStack(head)
        } else {
            null
        }

        // Build EntityMetadataProvider para enviar metadata compatible con PacketEvents 2.10.0
        val provider = object : EntityMetadataProvider {
            override fun entityData(version: ClientVersion): List<EntityData<*>> {
                val list = ArrayList<EntityData<*>>()

                // Índice 0: byte flags. Bits combinados:
                // 0x20 = invisible, 0x04 = no gravity (según ejemplos PacketEvents), 0x08 = marker (sin hitbox)
                val flags: Byte = ((0x20 or 0x04 or 0x08) and 0xFF).toByte()
                @Suppress("UNCHECKED_CAST")
                list.add(EntityData(0, EntityDataTypes.BYTE as com.github.retrooper.packetevents.protocol.entity.data.EntityDataType<Byte>, flags))

                // Índice 2: optional component (custom name) -> empty
                @Suppress("UNCHECKED_CAST")
                list.add(
                    EntityData(
                        2,
                        EntityDataTypes.OPTIONAL_ADV_COMPONENT as com.github.retrooper.packetevents.protocol.entity.data.EntityDataType<Optional<Component>>,
                        Optional.empty<Component>() // <-- tipo explícito para evitar error de inferencia
                    )
                )

                // Índice 3: customNameVisible (boolean)
                @Suppress("UNCHECKED_CAST")
                list.add(EntityData(3, EntityDataTypes.BOOLEAN as com.github.retrooper.packetevents.protocol.entity.data.EntityDataType<Boolean>, false))

                // Opcional: enviar helmet como OPTIONAL_ITEMSTACK en el índice apropiado.
                // Nota: el índice usado aquí (5) es un ejemplo; puede variar según mapeo/protocolo.
                if (peHead != null) {
                    @Suppress("UNCHECKED_CAST")
                    val optionalPe: Optional<PEItemStack> = Optional.of(peHead)
                    @Suppress("UNCHECKED_CAST")
                    list.add(
                        EntityData(
                            5,
                            EntityDataTypes.OPTIONAL_ITEMSTACK as com.github.retrooper.packetevents.protocol.entity.data.EntityDataType<Optional<PEItemStack>>,
                            optionalPe
                        )
                    )
                }

                return list
            }
        }

        // Registrar linked entity (con viewers iniciales)
        val r2 = radius * radius
        val viewers = mutableSetOf<UUID>()
        for (p in world.players) {
            val dx = p.location.x - center.x
            val dy = p.location.y - center.y
            val dz = p.location.z - center.z
            if (dx * dx + dy * dy + dz * dz <= r2) viewers.add(p.uniqueId)
        }
        val ownerMap = linked.computeIfAbsent(owner.uniqueId) { mutableMapOf() }
        ownerMap[localId] = LinkedEntity(entityId, entityUUID, center.clone(), radius, viewers.toMutableSet())

        // Enviar spawn+metadata a cada viewer (spawn constructor que acepta EntityMetadataProvider)
        for (viewerUuid in viewers) {
            val viewer = Bukkit.getPlayer(viewerUuid) ?: continue
            try {
                val spawnPacket = WrapperPlayServerSpawnLivingEntity(
                    entityId,
                    entityUUID,
                    protoEntityType,
                    Vector3d(center.x, center.y, center.z),
                    0f, 0f, 0f,
                    Vector3d.zero(),
                    provider
                )
                PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, spawnPacket)
            } catch (ex: Exception) {
                // Fallback: si la firma del constructor no coincide, enviamos spawn sin metadata y luego metadata separado
                Bukkit.getLogger().warning("No se pudo usar constructor spawn con provider (fallback): ${ex.message}")
                val spawnPacket2 = WrapperPlayServerSpawnLivingEntity(
                    entityId,
                    entityUUID,
                    protoEntityType,
                    Vector3d(center.x, center.y, center.z),
                    0f, 0f, 0f,
                    Vector3d.zero(),
                    emptyList<com.github.retrooper.packetevents.protocol.entity.data.EntityData<*>>() // lista vacía para evitar ambigüedad
                )
                PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, spawnPacket2)

                // enviar metadata por separado
                val metaPacket = WrapperPlayServerEntityMetadata(entityId, provider)
                PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, metaPacket)
            }

            // Además intentamos forzar envío de helmet mediante packet de equipment si convert fue exitoso
            if (peHead != null) {
                val pe = peHead
                sendEquipmentPacketToViewerSafely(viewer, entityId, pe)
            }
        }

        return entityId
    }

    /**
     * Obtiene el entityId asociado al owner/localId, o null si no existe.
     */
    fun getEntityId(owner: Player, localId: Int = 0): Int? {
        return linked[owner.uniqueId]?.get(localId)?.entityId
    }

    /**
     * Mueve la entidad ligada a owner/localId a newLocation para todos sus viewers.
     */
    fun moveLinkedArmorStand(owner: Player, localId: Int = 0, newLocation: Location) {
        val ent = linked[owner.uniqueId]?.get(localId) ?: return
        ent.center = newLocation.clone()
        for (viewerUuid in ent.viewers) {
            val viewer = Bukkit.getPlayer(viewerUuid) ?: continue
            val teleport = WrapperPlayServerEntityTeleport(ent.entityId, Vector3d(newLocation.x, newLocation.y, newLocation.z), newLocation.yaw, newLocation.pitch, true)
            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, teleport)
        }
    }

    /**
     * Elimina la entidad ligada a owner/localId.
     */
    fun destroyLinkedArmorStand(owner: Player, localId: Int = 0) {
        val ent = linked[owner.uniqueId]?.remove(localId) ?: return
        for (viewerUuid in ent.viewers) {
            val viewer = Bukkit.getPlayer(viewerUuid) ?: continue
            val destroy = WrapperPlayServerDestroyEntities(ent.entityId)
            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, destroy)
        }
    }

    /**
     * Recalcula viewers en el área (center,radius) y respawnea/destruye para nuevos/salientes.
     * Actualiza la lista de viewers en memoria.
     */
    fun updateViewers(owner: Player, localId: Int = 0) {
        val ownerMap = linked[owner.uniqueId] ?: return
        val ent = ownerMap[localId] ?: return
        val center = ent.center
        val radius = ent.radius
        val r2 = radius * radius
        val newViewers = mutableSetOf<UUID>()
        for (p in center.world?.players ?: emptyList()) {
            val dx = p.location.x - center.x
            val dy = p.location.y - center.y
            val dz = p.location.z - center.z
            if (dx * dx + dy * dy + dz * dz <= r2) newViewers.add(p.uniqueId)
        }

        val toAdd = newViewers - ent.viewers
        val toRemove = ent.viewers - newViewers

        val protoEntityType = EntityTypes.getByName("minecraft:armor_stand")
            ?: EntityTypes.getByName("armor_stand")
            ?: throw IllegalStateException("EntityType ARMOR_STAND no encontrado")

        // Re-usar provider: reconstruct provider similar to spawn (no easy access to peHead here, so we spawn minimal metadata)
        val provider = object : EntityMetadataProvider {
            override fun entityData(version: ClientVersion): List<EntityData<*>> {
                val list = ArrayList<EntityData<*>>()
                val flags: Byte = ((0x20 or 0x04 or 0x08) and 0xFF).toByte()
                @Suppress("UNCHECKED_CAST")
                list.add(EntityData(0, EntityDataTypes.BYTE as com.github.retrooper.packetevents.protocol.entity.data.EntityDataType<Byte>, flags))
                @Suppress("UNCHECKED_CAST")
                list.add(
                    EntityData(
                        2,
                        EntityDataTypes.OPTIONAL_ADV_COMPONENT as com.github.retrooper.packetevents.protocol.entity.data.EntityDataType<Optional<Component>>,
                        Optional.empty<Component>()
                    )
                )
                @Suppress("UNCHECKED_CAST")
                list.add(EntityData(3, EntityDataTypes.BOOLEAN as com.github.retrooper.packetevents.protocol.entity.data.EntityDataType<Boolean>, false))
                return list
            }
        }

        for (uuid in toAdd) {
            val viewer = Bukkit.getPlayer(uuid) ?: continue
            try {
                val spawnPacket = WrapperPlayServerSpawnLivingEntity(ent.entityId, ent.entityUUID, protoEntityType, Vector3d(center.x, center.y, center.z), 0f, 0f, 0f, Vector3d.zero(), provider)
                PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, spawnPacket)
            } catch (ex: Exception) {
                val spawnPacket2 = WrapperPlayServerSpawnLivingEntity(ent.entityId, ent.entityUUID, protoEntityType, Vector3d(center.x, center.y, center.z), 0f, 0f, 0f, Vector3d.zero(), emptyList<com.github.retrooper.packetevents.protocol.entity.data.EntityData<*>>())
                PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, spawnPacket2)
                val metaPacket = WrapperPlayServerEntityMetadata(ent.entityId, provider)
                PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, metaPacket)
            }
        }

        for (uuid in toRemove) {
            val viewer = Bukkit.getPlayer(uuid) ?: continue
            val destroy = WrapperPlayServerDestroyEntities(ent.entityId)
            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, destroy)
        }

        ent.viewers.clear()
        ent.viewers.addAll(newViewers)
    }

    // ----------------- Helpers -----------------

    /**
     * Intenta enviar paquete de equipment/helmet para que la cabeza texturizada se vea.
     * Usa reflexión para detectar distintas firmas en PacketEvents; adáptalo si conoces la firma exacta.
     */
    private fun sendEquipmentPacketToViewerSafely(viewer: Player, entityId: Int, peHead: PEItemStack) {
        try {
            val equipClass = try { Class.forName("com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment") } catch (_: ClassNotFoundException) { null }
            if (equipClass != null) {
                val ctors = equipClass.constructors
                for (ctor in ctors) {
                    val params = ctor.parameterTypes
                    try {
                        // Firma posible: (int entityId, java.util.List entries)
                        if (params.size == 2 && java.util.List::class.java.isAssignableFrom(params[1])) {
                            val list = java.util.ArrayList<Any>()
                            // usamos SimpleEntry<slotIndex, item>
                            val entry = java.util.AbstractMap.SimpleEntry<Int, Any>(4, peHead) // 4 = helmet index assumption
                            list.add(entry)
                            val instance = ctor.newInstance(entityId, list)
                            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, instance)
                            return
                        }
                        // Firma posible: (int entityId, int slot, ItemStack)
                        if (params.size == 3 && params[0] == Int::class.javaPrimitiveType) {
                            val slotIndex = 4
                            val instance = ctor.newInstance(entityId, slotIndex, peHead)
                            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, instance)
                            return
                        }
                    } catch (ex: Exception) {
                        // probar próximo constructor
                    }
                }
            }
            Bukkit.getLogger().warning("No se pudo enviar equipment (falla de firmas detectadas). Adapta sendEquipmentPacketToViewerSafely() si conoces WrapperPlayServerEntityEquipment en tu JAR de PacketEvents 2.10.0.")
        } catch (e: Exception) {
            Bukkit.getLogger().warning("Error intentando enviar equipment packet: ${e.message}")
        }
    }

    /**
     * Crea un org.bukkit ItemStack PLAYER_HEAD con GameProfile texturizada (reflexión, no requiere authlib en tiempo de compilación).
     */
    private fun createBukkitSkullWithTexture(textureUrl: String): ItemStack {
        val head = ItemStack(Material.PLAYER_HEAD, 1)
        val meta = head.itemMeta
        if (meta !is SkullMeta) return head

        val json = """{"textures":{"SKIN":{"url":"$textureUrl"}}}"""
        val encoded = Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))

        try {
            val gpClass = Class.forName("com.mojang.authlib.GameProfile")
            val propClass = Class.forName("com.mojang.authlib.properties.Property")
            val gpCtor: Constructor<*> = gpClass.getConstructor(UUID::class.java, String::class.java)
            val profile = gpCtor.newInstance(UUID.randomUUID(), null)
            val propCtor: Constructor<*> = propClass.getConstructor(String::class.java, String::class.java)
            val prop = propCtor.newInstance("textures", encoded)
            val getProps = gpClass.getMethod("getProperties")
            val props = getProps.invoke(profile)
            try {
                val put = props::class.java.getMethod("put", Any::class.java, Any::class.java)
                put.invoke(props, "textures", prop)
            } catch (_: NoSuchMethodException) {
                // ignore
            }

            try {
                val setOwner = meta.javaClass.getMethod("setOwnerProfile", gpClass)
                setOwner.invoke(meta, profile)
            } catch (noMethod: NoSuchMethodException) {
                val field = meta.javaClass.getDeclaredField("profile")
                field.isAccessible = true
                field.set(meta, profile)
            }
            head.itemMeta = meta
        } catch (cnfe: ClassNotFoundException) {
            Bukkit.getLogger().warning("authlib no encontrada: la cabeza no tendrá textura personalizada.")
        } catch (e: Exception) {
            Bukkit.getLogger().warning("Error creando skull GameProfile por reflexión: ${e.message}")
        }
        return head
    }

    /**
     * Intenta convertir org.bukkit ItemStack a com.github.retrooper.packetevents.protocol.item.ItemStack mediante reflexión.
     * Devuelve null si no pudo; en ese caso la cabeza no será enviada como equipment hasta ajustar la conversión.
     */
    private fun convertBukkitToPEItemStack(bukkitItem: ItemStack): PEItemStack? {
        try {
            val peClass = Class.forName("com.github.retrooper.packetevents.protocol.item.ItemStack")
            try {
                val fromBukkit = peClass.getMethod("fromBukkit", ItemStack::class.java)
                val pe = fromBukkit.invoke(null, bukkitItem) as? PEItemStack
                if (pe != null) return pe
            } catch (_: NoSuchMethodException) { }
            try {
                val ctor = peClass.getConstructor(ItemStack::class.java)
                val pe = ctor.newInstance(bukkitItem) as? PEItemStack
                if (pe != null) return pe
            } catch (_: NoSuchMethodException) { }
            val utilNames = arrayOf(
                "com.github.retrooper.packetevents.protocol.item.ItemStackConverter",
                "com.github.retrooper.packetevents.utils.item.ItemStackConverter",
                "com.github.retrooper.packetevents.utils.ItemStackConverter"
            )
            for (n in utilNames) {
                try {
                    val util = Class.forName(n)
                    val method = util.getMethod("fromBukkit", ItemStack::class.java)
                    val pe = method.invoke(null, bukkitItem) as? PEItemStack
                    if (pe != null) return pe
                } catch (_: ClassNotFoundException) {}
            }
        } catch (e: ClassNotFoundException) {
            Bukkit.getLogger().warning("PE ItemStack class not found: ${e.message}")
        } catch (e: Exception) {
            Bukkit.getLogger().warning("Error converting Bukkit->PE ItemStack: ${e.message}")
        }
        return null
    }
}