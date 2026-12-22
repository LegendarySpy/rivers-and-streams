package dev.legendaryspy.riversandstreams.lab;

import java.util.LinkedHashMap;
import java.util.Map;
import dev.legendaryspy.riversandstreams.core.Params;
import dev.legendaryspy.riversandstreams.core.region.RegionPlanner;
import dev.legendaryspy.riversandstreams.lab.source.FieldSource;
import dev.legendaryspy.riversandstreams.lab.world.FieldWorld;
import dev.legendaryspy.riversandstreams.lab.world.MinecraftWorld;
import dev.legendaryspy.riversandstreams.lab.world.World;

/**
 * Worlds by name, "mc" (exact vanilla terrain, terrain-mc) or "field" (synthetic infinite terrain), and their
 * planners. Shared by every command so one JVM (lab serve) builds each (source, seed) once and keeps its caches warm
 * across runs. Only the most recently used few are kept; an evicted world is closed (its terrain threads stop)
 * together with its planner, which is safe because requests run one at a time and fetch their world when they start.
 */
final class Sources {
    /** The planner's constants, for the world settings in {@code -Driversandstreams.settings=streams,width,maxWidth,lakes,bends} if given. */
    static Params params() {
        String s = System.getProperty("riversandstreams.settings");
        if (s == null) return Params.defaults();
        double[] v = java.util.Arrays.stream(s.split(",")).mapToDouble(Double::parseDouble).toArray();
        return Params.defaults().scaled(new dev.legendaryspy.riversandstreams.core.WorldSettings(v[0], v[1], (int) v[2], v[3], v[4]));
    }

    private Sources() {}

    /** (source, seed) pairs kept: enough for the fixture seeds on both sources. */
    private static final int KEEP = 4;
    /** Region plans each shared planner keeps. */
    private static final int PLANS = 16;

    private record Key(String name, long seed) {}

    private static final class Warm {
        final World world;
        RegionPlanner planner;

        Warm(World world) { this.world = world; }
    }

    private static final Map<Key, Warm> CACHE = new LinkedHashMap<>(8, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Key, Warm> e) {
            if (size() <= KEEP) return false;
            e.getValue().world.close();
            return true;
        }
    };

    static synchronized World world(String name, long seed) { return entry(name, seed).world; }

    /** The shared planner: its region plans and coarse field stay cached across commands. */
    static synchronized RegionPlanner planner(String name, long seed) {
        Warm e = entry(name, seed);
        if (e.planner == null) e.planner = new RegionPlanner(e.world.terrain(), params(), seed, PLANS);
        return e.planner;
    }

    private static Warm entry(String name, long seed) {
        return CACHE.computeIfAbsent(new Key(name, seed), k -> new Warm(switch (name) {
            case "mc" -> new MinecraftWorld(seed);
            case "field" -> new FieldWorld(seed);
            case "valley" -> new FieldWorld(new FieldSource(seed, FieldSource::valley));
            default -> throw new IllegalArgumentException("unknown world " + name);
        }));
    }
}
