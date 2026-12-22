package dev.legendaryspy.riversandstreams.fabric.client;

import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.tags.FluidTags;
import dev.legendaryspy.riversandstreams.fabric.RiverParticles;

/**
 * A puff of white water at the foot of a waterfall, in the game's own geyser textures so texture packs restyle it.
 * Solid puffs overlap in depth, and each brightens from water colour to white as it leaps, which gives the splash body.
 */
final class MistParticle extends SingleQuadParticle {
    private final SpriteSet sprites;
    private final double foot;
    private final float shade;

    private MistParticle(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, SpriteSet sprites) {
        super(level, x, y, z, sprites.first());
        this.sprites = sprites;
        this.xd = xd;
        this.yd = yd;
        this.zd = zd;
        foot = y;
        shade = 0.88F + random.nextFloat() * 0.12F;
        hasPhysics = false;
        gravity = 0.05F;
        friction = 0.96F;
        float big = random.nextFloat();
        quadSize = 0.25F + 0.5F * big * big;
        lifetime = 26 + random.nextInt(16);
        light();
    }

    @Override
    public void tick() {
        super.tick();
        double floor = foot + 0.4 * quadSize; // it floats, and is gone where it drifts into water
        if (y < floor) { setPos(x, floor, z); yd = 0; }
        if (level.getFluidState(BlockPos.containing(x, y, z)).is(FluidTags.WATER)) remove();
        setSpriteFromAge(sprites);
        light();
    }

    private void light() {
        float white = (float) Math.clamp((y - foot) / 0.6, 0, 1);
        setColor(shade * (0.72F + 0.28F * white), shade * (0.84F + 0.16F * white), shade * (0.94F + 0.06F * white));
    }

    @Override
    public Layer getLayer() { return Layer.OPAQUE; }

    static void register() {
        ParticleProviderRegistry.getInstance().register(RiverParticles.MIST, (ParticleProviderRegistry.PendingParticleProvider<SimpleParticleType>) sprites ->
            (type, level, x, y, z, xd, yd, zd, random) -> new MistParticle(level, x, y, z, xd, yd, zd, sprites));
    }
}
