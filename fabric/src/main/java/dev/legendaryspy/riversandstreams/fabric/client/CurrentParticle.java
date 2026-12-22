package dev.legendaryspy.riversandstreams.fabric.client;

import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.world.level.material.Fluids;
import dev.legendaryspy.riversandstreams.core.flow.FlowLayer;
import dev.legendaryspy.riversandstreams.fabric.Flows;
import dev.legendaryspy.riversandstreams.fabric.RiverParticles;

/**
 * A bubble or foam fleck carried by the planned current. Each tick it reads the flow where it is and eases toward the
 * water's surface speed, so it follows the stream around bends and speeds up in rapids. Bubbles rise slowly and pop at
 * the surface; foam stays on the surface and fades out.
 */
final class CurrentParticle extends SingleQuadParticle {
    /** Surface speed in blocks per tick: still-looking water to rapids. */
    private static final double SLOWEST = 0.03, FASTEST = 0.18;
    /** Share of the gap to the current's velocity closed each tick. */
    private static final double FOLLOW = 0.25;

    /** Foam is the game's blue splash picture, so it stays faint. */
    private static final float FOAM_ALPHA = 0.6F;

    private final boolean bubble;
    private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();

    private CurrentParticle(ClientLevel level, double x, double y, double z, TextureAtlasSprite sprite, boolean bubble) {
        super(level, x, y, z, sprite);
        this.bubble = bubble;
        this.hasPhysics = bubble;
        this.gravity = 0;
        this.friction = 1;
        this.setSize(0.02F, 0.02F);
        if (bubble) {
            quadSize *= random.nextFloat() * 0.6F + 0.2F;
            lifetime = 12 + random.nextInt(20);
            yd = 0.004 + random.nextFloat() * 0.006;
        } else {
            quadSize *= random.nextFloat() * 0.5F + 0.5F;
            lifetime = 30 + random.nextInt(50);
            alpha = FOAM_ALPHA;
        }
        follow(1);
    }

    @Override
    public void tick() {
        xo = x; yo = y; zo = z;
        if (age++ >= lifetime) { remove(); return; }
        if (!follow(FOLLOW) && bubble) { remove(); return; }
        move(xd, yd, zd);
        if (!bubble && age > lifetime - 10) alpha = FOAM_ALPHA * (lifetime - age) / 10F;
        at.set(x, y - (bubble ? 0 : 0.1), z);
        if (level.getFluidState(at).getType() != Fluids.WATER) remove();
    }

    /** Eases the horizontal velocity toward the planned current here; false where no current is planned. */
    private boolean follow(double share) {
        at.set(x, y - (bubble ? 0 : 0.1), z);
        FlowLayer.Entry e = Flows.entryAt(level, at);
        if (e == null || e.speed() == 0) {
            xd *= 0.9; zd *= 0.9;
            return false;
        }
        double a = e.radians(), speed = SLOWEST + (FASTEST - SLOWEST) * e.speed() / 255.0;
        xd += (Math.cos(a) * speed - xd) * share;
        zd += (Math.sin(a) * speed - zd) * share;
        return true;
    }

    @Override
    public Layer getLayer() { return bubble ? Layer.OPAQUE : Layer.TRANSLUCENT; }

    static void register() {
        ParticleProviderRegistry.getInstance().register(RiverParticles.BUBBLE, (ParticleProviderRegistry.PendingParticleProvider<SimpleParticleType>) sprites -> provider(sprites, true));
        ParticleProviderRegistry.getInstance().register(RiverParticles.FOAM, (ParticleProviderRegistry.PendingParticleProvider<SimpleParticleType>) sprites -> provider(sprites, false));
    }

    private static ParticleProvider<SimpleParticleType> provider(SpriteSet sprites, boolean bubble) {
        return (type, level, x, y, z, xa, ya, za, random) -> new CurrentParticle(level, x, y, z, sprites.get(random), bubble);
    }
}
