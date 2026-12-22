package dev.legendaryspy.riversandstreams.core.world;

/** Solid materials the core distinguishes. Ids 1..63; the mod maps them to block states. */
public final class Material {
    private Material() {}

    public static final int STONE = 1, DEEPSLATE = 2, DIRT = 3, GRASS = 4, SAND = 5, RED_SAND = 6, GRAVEL = 7,
        CLAY = 8, SANDSTONE = 9, RED_SANDSTONE = 10, TERRACOTTA = 11, SNOW = 12, ICE = 13, MUD = 14, PODZOL = 15,
        MYCELIUM = 16, COARSE_DIRT = 17, MOSS = 18, CALCITE = 19, TUFF = 20, BEDROCK = 21, OTHER = 22,
        POWDER_SNOW = 23, PACKED_ICE = 24, BLUE_ICE = 25, COBBLESTONE = 26, MOSSY_COBBLESTONE = 27;

    private static final String[] NAMES = {
        "?", "stone", "deepslate", "dirt", "grass", "sand", "red_sand", "gravel", "clay", "sandstone",
        "red_sandstone", "terracotta", "snow", "ice", "mud", "podzol", "mycelium", "coarse_dirt", "moss", "calcite",
        "tuff", "bedrock", "other", "powder_snow", "packed_ice", "blue_ice", "cobblestone", "mossy_cobblestone"
    };

    public static String name(int id) { return id > 0 && id < NAMES.length ? NAMES[id] : "solid" + id; }

    public static boolean isSandy(int id) { return id == SAND || id == RED_SAND || id == SANDSTONE || id == RED_SANDSTONE; }
    /** Sand and gravel fall when nothing holds them up. */
    public static boolean falls(int id) { return id == SAND || id == RED_SAND || id == GRAVEL; }
    public static boolean isSoil(int id) {
        return id == DIRT || id == GRASS || id == PODZOL || id == MYCELIUM || id == COARSE_DIRT || id == MOSS;
    }
    public static boolean isSnowy(int id) { return id == SNOW || id == ICE || id == POWDER_SNOW || id == PACKED_ICE || id == BLUE_ICE; }
}
