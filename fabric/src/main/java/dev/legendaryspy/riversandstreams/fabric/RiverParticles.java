package dev.legendaryspy.riversandstreams.fabric;

import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;

/** Particle types that ride the planned current (client only spawns them; registered on both sides). */
public final class RiverParticles {
    private RiverParticles() {}

    public static final SimpleParticleType BUBBLE = Registry.register(BuiltInRegistries.PARTICLE_TYPE,
        RiversAndStreams.id("current_bubble"), FabricParticleTypes.simple());
    public static final SimpleParticleType FOAM = Registry.register(BuiltInRegistries.PARTICLE_TYPE,
        RiversAndStreams.id("current_foam"), FabricParticleTypes.simple());

    public static final SimpleParticleType MIST = Registry.register(BuiltInRegistries.PARTICLE_TYPE,
        RiversAndStreams.id("waterfall_mist"), FabricParticleTypes.simple());

    static void register() {} // loads the class
}
