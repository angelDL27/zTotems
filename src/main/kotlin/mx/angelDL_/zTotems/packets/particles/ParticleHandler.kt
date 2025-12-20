package mx.angelDL_.packetsExample.packets.particles

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.protocol.particle.Particle
import com.github.retrooper.packetevents.protocol.particle.data.ParticleData
import com.github.retrooper.packetevents.protocol.particle.type.ParticleType
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerParticle
import com.github.retrooper.packetevents.util.Vector3d
import com.github.retrooper.packetevents.util.Vector3f
import org.bukkit.Location
import org.bukkit.entity.Player

object ParticleHandler {

    /**
     * Envía un particle específico a un jugador.
     * @param longDistance flag "long distance" (puede cambiar comportamiento del cliente con la distancia).
     * @param alwaysVisible añadido en 1.21.4 (ver explicación abajo).
     */
    fun sendParticle(
        player: Player,
        particle: Particle<*>,
        location: Location,
        offset: Vector3f,
        speed: Float,
        particleCount: Int,
        longDistance: Boolean = true,
        alwaysVisible: Boolean = false
    ) {
        val packet = WrapperPlayServerParticle(
            particle,
            longDistance,
            Vector3d(location.x, location.y, location.z),
            offset,
            speed,
            particleCount,
            alwaysVisible
        )
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet)
    }

    /**
     * Sobrecarga: acepta un ParticleType y crea un Particle con datos vacíos (útil para partículas sin datos).
     * Para partículas que requieran datos (ej. BLOCK/ITEM) crea el Particle manualmente con su ParticleData.
     */
    fun sendParticle(
        player: Player,
        particleType: ParticleType<*>,
        location: Location,
        offset: Vector3f,
        speed: Float,
        particleCount: Int,
        longDistance: Boolean = true,
        alwaysVisible: Boolean = false
    ) {
        val particle = Particle(particleType as ParticleType<ParticleData>, ParticleData.emptyData())
        sendParticle(player, particle, location, offset, speed, particleCount, longDistance, alwaysVisible)
    }

    /**
     * Envía una Partícula a TODOS los jugadores dentro de un radio (en la misma world) alrededor de `center`.
     * @param center ubicación central
     * @param radius radio en bloques
     */
    fun sendParticleToRadius(
        center: Location,
        radius: Double,
        particle: Particle<*>,
        offset: Vector3f,
        speed: Float,
        particleCount: Int,
        longDistance: Boolean = true,
        alwaysVisible: Boolean = false
    ) {
        val worldPlayers = center.world?.players ?: return
        val r2 = radius * radius
        for (player in worldPlayers) {
            // Comprobamos misma world y distancia
            if (player.location.world == center.world) {
                val dx = player.location.x - center.x
                val dz = player.location.z - center.z
                val dy = player.location.y - center.y
                val dist2 = dx * dx + dy * dy + dz * dz
                if (dist2 <= r2) {
                    sendParticle(player, particle, center, offset, speed, particleCount, longDistance, alwaysVisible)
                }
            }
        }
    }

    /**
     * Variante que acepta ParticleType (crea Particle con datos vacíos).
     */
    fun sendParticleToRadius(
        center: Location,
        radius: Double,
        particleType: ParticleType<*>,
        offset: Vector3f,
        speed: Float,
        particleCount: Int,
        longDistance: Boolean = true,
        alwaysVisible: Boolean = false
    ) {
        val particle = Particle(particleType as ParticleType<ParticleData>, ParticleData.emptyData())
        sendParticleToRadius(center, radius, particle, offset, speed, particleCount, longDistance, alwaysVisible)
    }

    /**
     * Helper: obtener Particle por nombre "minecraft:flame", "minecraft:cloud", etc.
     */
    fun particleByName(name: String): Particle<*>? {
        val type = ParticleTypes.getByName(name) ?: return null
        return Particle(type as ParticleType<ParticleData>, ParticleData.emptyData())
    }
}