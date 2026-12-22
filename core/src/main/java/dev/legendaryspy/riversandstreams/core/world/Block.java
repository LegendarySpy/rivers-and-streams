package dev.legendaryspy.riversandstreams.core.world;

/**
 * The small block vocabulary the core understands, packed in one byte.
 *
 * <pre>
 * 0x00          air
 * 0x01..0x3F    solid terrain, value is a {@link Material} id
 * 0x40          non-terrain that water replaces (plants, snow layers): absent for decisions
 * 0x41          non-terrain that holds water (logs, leaves): absent for decisions
 * 0x42          lava
 * 0x80..0xFF    water: bit 0x40 source, bit 0x20 falling, bits 0..3 amount 1..8
 * </pre>
 *
 * Water mirrors vanilla 26.4 fluid state: one water fluid with a source flag, an amount (1..8, sources are 8)
 * and a falling flag.
 */
public final class Block {
    private Block() {}

    public static final byte AIR = 0;
    public static final byte PLANT = 0x40;
    public static final byte WOODY = 0x41;
    public static final byte LAVA = 0x42;

    private static final int WATER_BIT = 0x80, SOURCE_BIT = 0x40, FALLING_BIT = 0x20, AMOUNT_MASK = 0x0F;

    public static final byte SOURCE = water(true, false, 8);

    public static byte solid(int material) {
        if (material < 1 || material > 0x3F) throw new IllegalArgumentException("material " + material);
        return (byte) material;
    }

    /** Water state. Sources always have amount 8 and are never falling. */
    public static byte water(boolean source, boolean falling, int amount) {
        if (source) return (byte) (WATER_BIT | SOURCE_BIT | 8);
        if (amount < 1 || amount > 8) throw new IllegalArgumentException("amount " + amount);
        return (byte) (WATER_BIT | (falling ? FALLING_BIT : 0) | amount);
    }

    public static byte flowing(int amount, boolean falling) { return water(false, falling, amount); }

    public static boolean isAir(byte b) { return b == AIR; }
    public static boolean isSolid(byte b) { return b >= 1 && b <= 0x3F; }
    public static int material(byte b) { return isSolid(b) ? b : 0; }
    public static boolean isNonTerrain(byte b) { return b == PLANT || b == WOODY; }
    public static boolean isWater(byte b) { return (b & WATER_BIT) != 0; }
    public static boolean isSource(byte b) { return (b & (WATER_BIT | SOURCE_BIT)) == (WATER_BIT | SOURCE_BIT); }
    public static boolean isFalling(byte b) { return isWater(b) && (b & FALLING_BIT) != 0; }
    public static int amount(byte b) { return isWater(b) ? b & AMOUNT_MASK : 0; }

    /**
     * True when the block keeps water out: a full solid block (except powder snow, which water washes away), woody
     * non-terrain, or lava for our purposes.
     */
    public static boolean holdsWater(byte b) { return isSolid(b) && b != Material.POWDER_SNOW || b == WOODY || b == LAVA; }

    public static String name(byte b) {
        if (b == AIR) return "air";
        if (isSolid(b)) return Material.name(b);
        if (b == PLANT) return "plant";
        if (b == WOODY) return "woody";
        if (b == LAVA) return "lava";
        if (isSource(b)) return "water_source";
        return "water_" + amount(b) + (isFalling(b) ? "_falling" : "");
    }
}
