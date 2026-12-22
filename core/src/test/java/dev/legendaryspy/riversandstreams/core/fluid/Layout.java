package dev.legendaryspy.riversandstreams.core.fluid;

import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.Material;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/**
 * Text pictures of small block volumes for tests. Layers are listed top first and separated by a blank line; in a
 * layer, rows run north to south (z up) and columns west to east (x up).
 *
 * <pre>
 * #  stone        .  air        S  water source     1..7  flowing water of that amount     F  falling water
 * p  plant        w  woody      L  lava             o     powder snow
 * </pre>
 *
 * Everything outside the volume is stone.
 */
final class Layout {
    private Layout() {}

    static final byte STONE = Block.solid(Material.STONE);
    static final byte POWDER_SNOW = Block.solid(Material.POWDER_SNOW);

    static VoxelVolume parse(String text) {
        String[] layers = text.strip().split("\\n\\s*\\n");
        String[][] rows = new String[layers.length][];
        for (int l = 0; l < layers.length; l++) rows[l] = layers[l].strip().split("\\s*\\n\\s*");
        int sizeY = layers.length, sizeZ = rows[0].length, sizeX = rows[0][0].length();
        VoxelVolume v = new VoxelVolume(0, 0, sizeX, sizeZ, 0, sizeY, STONE);
        for (int l = 0; l < sizeY; l++) {
            if (rows[l].length != sizeZ) throw new IllegalArgumentException("layer " + l + " has " + rows[l].length + " rows");
            for (int z = 0; z < sizeZ; z++) {
                if (rows[l][z].length() != sizeX) throw new IllegalArgumentException("layer " + l + " row " + z);
                for (int x = 0; x < sizeX; x++) v.set(x, sizeY - 1 - l, z, block(rows[l][z].charAt(x)));
            }
        }
        return v;
    }

    static String render(VoxelVolume v) {
        StringBuilder sb = new StringBuilder();
        for (int y = v.minY + v.sizeY - 1; y >= v.minY; y--) {
            for (int z = v.z0; z < v.z0 + v.sizeZ; z++) {
                for (int x = v.x0; x < v.x0 + v.sizeX; x++) sb.append(symbol(v.get(x, y, z)));
                sb.append('\n');
            }
            if (y > v.minY) sb.append('\n');
        }
        return sb.toString();
    }

    /** Normalises a picture the same way {@link #render} prints one. */
    static String picture(String text) { return render(parse(text)); }

    private static byte block(char c) {
        return switch (c) {
            case '#' -> STONE;
            case '.' -> Block.AIR;
            case 'S' -> Block.SOURCE;
            case 'F' -> WaterSim.FALLING;
            case 'p' -> Block.PLANT;
            case 'w' -> Block.WOODY;
            case 'L' -> Block.LAVA;
            case 'o' -> POWDER_SNOW;
            default -> {
                if (c < '1' || c > '7') throw new IllegalArgumentException("symbol " + c);
                yield Block.flowing(c - '0', false);
            }
        };
    }

    private static char symbol(byte b) {
        if (b == Block.AIR) return '.';
        if (b == Block.SOURCE) return 'S';
        if (b == WaterSim.FALLING) return 'F';
        if (Block.isWater(b)) return (char) ('0' + Block.amount(b));
        if (b == Block.PLANT) return 'p';
        if (b == Block.WOODY) return 'w';
        if (b == Block.LAVA) return 'L';
        return b == POWDER_SNOW ? 'o' : '#';
    }
}
