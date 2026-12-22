package dev.legendaryspy.riversandstreams.fabric.client;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceMetadata;
import org.jspecify.annotations.Nullable;
import dev.legendaryspy.riversandstreams.fabric.RiversAndStreams;

/** The flowing water texture in use, vanilla's or a resource pack's, running at a third of its pace for slow currents. */
public record SlowWater() implements SpriteSource {
    public static final MapCodec<SlowWater> CODEC = MapCodec.unit(SlowWater::new);
    public static final Identifier SPRITE = RiversAndStreams.id("block/water_flow_slow");
    private static final Identifier FLOWING = Identifier.withDefaultNamespace("block/water_flow");
    private static final int PACE = 3;

    /** The baked texture, set whenever fluid models are. */
    public static volatile Material.@Nullable Baked baked;

    @Override
    public void run(ResourceManager resources, Output output) {
        resources.getResource(TEXTURE_ID_CONVERTER.idToFile(FLOWING)).ifPresent(water ->
            output.add(SPRITE, new Resource(water.source(), water::open, () -> slowed(water.metadata()))));
    }

    @Override
    public MapCodec<SlowWater> codec() { return CODEC; }

    private static ResourceMetadata slowed(ResourceMetadata original) {
        return new ResourceMetadata() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> Optional<T> getSection(MetadataSectionType<T> type) {
                Optional<T> section = original.getSection(type);
                return type != AnimationMetadataSection.TYPE ? section : (Optional<T>) section.map(s -> slowed((AnimationMetadataSection) s));
            }
        };
    }

    private static AnimationMetadataSection slowed(AnimationMetadataSection a) {
        Optional<List<net.minecraft.client.resources.metadata.animation.AnimationFrame>> frames = a.frames().map(list -> list.stream()
            .map(f -> new net.minecraft.client.resources.metadata.animation.AnimationFrame(f.index(), f.time().map(t -> t * PACE))).toList());
        return new AnimationMetadataSection(frames, a.frameWidth(), a.frameHeight(), a.defaultFrameTime() * PACE, true);
    }
}
