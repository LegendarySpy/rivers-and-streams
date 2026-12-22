package dev.legendaryspy.riversandstreams.lab.synth;

import java.util.Arrays;
import java.util.function.IntBinaryOperator;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.FineInput;
import dev.legendaryspy.riversandstreams.core.hydro.Flood;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;
import dev.legendaryspy.riversandstreams.core.terrain.VoxelTerrain;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.Material;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/** Builders for synthetic terrain: analytic heightfields turned into voxel volumes and planner input. */
public final class Synth {
    private Synth() {}

    public static final int MIN_Y = 0, HEIGHT = 192, SEA = 63;

    /** Stone up to H with a grass (or sand at the shore) top, sea water up to SEA - 1 where H < SEA - 1. */
    public static VoxelVolume volume(int size, IntBinaryOperator height, boolean sea) {
        VoxelVolume v = new VoxelVolume(0, 0, size, size, MIN_Y, HEIGHT, Block.solid(Material.STONE));
        for (int z = 0; z < size; z++)
            for (int x = 0; x < size; x++) {
                int h = height.applyAsInt(x, z);
                for (int y = MIN_Y; y <= h; y++) v.set(x, y, z, Block.solid(Material.STONE));
                if (h >= MIN_Y) v.set(x, h, z, Block.solid(h <= SEA + 1 ? Material.SAND : Material.GRASS));
                if (h >= 1) v.set(x, h - 1, z, Block.solid(Material.DIRT));
                if (sea) for (int y = h + 1; y <= SEA - 1; y++) v.set(x, y, z, Block.SOURCE);
            }
        return v;
    }

    public static FineInput input(VoxelVolume v, double wetness, double dryness, boolean openEdges) {
        Window w = new Window(v.x0, v.z0, v.sizeX, v.sizeZ);
        TerrainTile t = VoxelTerrain.tile(v);
        float[] wet = new float[w.size()], dry = new float[w.size()];
        Arrays.fill(wet, (float) wetness);
        Arrays.fill(dry, (float) dryness);
        boolean[] owned = new boolean[w.size()];
        Arrays.fill(owned, true);
        int[] floor = new int[w.size()];
        Arrays.fill(floor, Flood.NOT_SEED);
        if (openEdges) for (int i = 0; i < w.size(); i++) if (w.isEdge(i)) floor[i] = t.top[i];
        return new FineInput(w, t, wet, dry, owned, floor, java.util.List.of(), 1, SEA, MIN_Y, MIN_Y + HEIGHT, FineInput.ToSea.NONE);
    }

    /** Small synthetic windows need a lower channel threshold and smaller lakes than worldgen regions. */
    public static Params params(double q0) {
        return Params.defaults().with("q0", q0).with("lMin", 16).with("lakeMinArea", 24).with("aW", 0.06).with("aD", 0.08);
    }

    public static int clampY(double y) { return (int) Math.max(MIN_Y + 1, Math.min(MIN_Y + HEIGHT - 2, Math.floor(y))); }
}
