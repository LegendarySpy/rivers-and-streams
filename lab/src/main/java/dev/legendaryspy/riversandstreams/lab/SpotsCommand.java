package dev.legendaryspy.riversandstreams.lab;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import dev.legendaryspy.riversandstreams.core.channel.Centerline;
import dev.legendaryspy.riversandstreams.core.channel.Reach;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.hydro.Hydrology;
import dev.legendaryspy.riversandstreams.core.lake.Lake;
import dev.legendaryspy.riversandstreams.core.plan.FinePlan;
import dev.legendaryspy.riversandstreams.core.region.RegionGrid;
import dev.legendaryspy.riversandstreams.core.region.RegionPlan;
import dev.legendaryspy.riversandstreams.core.region.RegionPlanner;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainSource;
import dev.legendaryspy.riversandstreams.core.terrain.TerrainTile;

/**
 * lab spots: plans a block of regions the way lab region and lab check do, picks the most interesting water spots
 * (widest reaches, meander bends, confluences, falls, lakes with their outlet, steep mountain reaches, river mouths)
 * and writes camera poses for the screenshot harness (fabric RiverShots), one {@code name x y z yaw pitch} per line.
 */
final class SpotsCommand {
    private SpotsCommand() {}

    enum Cat { WIDE, BEND, CONFLUENCE, FALL, LAKE, MOUNTAIN, MOUTH }

    /** A target on the water surface: point, unit flow direction, water level W, and the numbers for the table. */
    record Spot(Cat cat, double x, double z, double fx, double fz, int level, double width, int depth, double score) {}

    record Pose(double x, double y, double z, double yaw, double pitch) {}

    record Shot(Spot spot, Pose pose) {}

    /** Samples per stretch of a reach that may give one candidate per category, so long reaches offer several. */
    private static final int STRETCH = 120;
    private static final double MIN_SPACING = 150;
    /** Spectator eye height above the teleported position. */
    private static final double EYE = 1.62;
    /** Terrain tile radius around a target: the farthest camera plus its 5 x 5 clearance check. */
    private static final int TILE = 48;

    static int run(Lab.Options o) throws Exception {
        String source = o.get("source", "mc");
        long seed = o.getLong("seed", 42);
        int span = o.getInt("span", 1), count = o.getInt("count", 8);
        RegionPlanner planner = Sources.planner(source, seed);
        long first = RegionCommand.regionArg(o, planner.grid());
        int lx0 = RegionGrid.lx(first), lz0 = RegionGrid.lz(first);
        List<Long> ids = new ArrayList<>();
        for (int dz = 0; dz < span; dz++) for (int dx = 0; dx < span; dx++) ids.add(RegionGrid.id(lx0 + dx, lz0 + dz));
        Path out = o.has("out") ? Path.of(o.get("out", ""))
            : Path.of("lab-out/spots").resolve(source + "-" + seed + "-" + lx0 + "_" + lz0 + (span > 1 ? "-x" + span : "") + ".txt");

        long t0 = System.nanoTime();
        List<RegionPlan> plans = ids.parallelStream().map(planner::plan).toList();
        TerrainSource terrain = Sources.world(source, seed).terrain();
        List<Spot> all = new ArrayList<>();
        for (RegionPlan r : plans) candidates(r.fine(), terrain.seaLevel(), all);
        System.out.printf(Locale.ROOT, "planned %d regions in %.1f s, candidates %s%n", plans.size(), (System.nanoTime() - t0) / 1e9,
            counts(all).toString().toLowerCase(Locale.ROOT));

        List<Shot> shots = select(all, count, terrain);
        Map<Cat, Integer> index = new EnumMap<>(Cat.class);
        StringBuilder file = new StringBuilder(String.format(Locale.ROOT, "# lab spots %s seed %d region %d,%d span %d%n", source, seed, lx0, lz0, span));
        System.out.printf(Locale.ROOT, "%-14s %7s %4s %7s %6s %5s %5s %5s%n", "spot", "x", "y", "z", "width", "depth", "level", "score");
        for (Shot shot : shots) {
            Spot s = shot.spot();
            Pose p = shot.pose();
            String name = s.cat().name().toLowerCase(Locale.ROOT) + "-" + index.merge(s.cat(), 1, Integer::sum);
            file.append(String.format(Locale.ROOT, "%s %.1f %.1f %.1f %.1f %.1f%n", name, p.x(), p.y(), p.z(), p.yaw(), p.pitch()));
            System.out.printf(Locale.ROOT, "%-14s %7d %4d %7d %6.1f %5d %5d %5.1f%n", name, (int) Math.floor(s.x()), s.level() + 1,
                (int) Math.floor(s.z()), s.width(), s.depth(), s.level(), s.score());
        }
        if (out.getParent() != null) Files.createDirectories(out.getParent());
        Files.writeString(out, file);
        System.out.println("wrote " + shots.size() + " poses to " + out);
        return shots.isEmpty() ? 1 : 0;
    }

    /**
     * Greedy pick: first the best spot of each category present (of the {@code count} categories with the best
     * spots, rarest first so a lone confluence is not crowded out by a nearby spot of a common kind), then the
     * highest scores, each further spot of a category already chosen discounted so the set stays varied. Every
     * spot keeps MIN_SPACING from the others and needs a camera pose with a clear view. Ranked by score.
     */
    static List<Shot> select(List<Spot> all, int count, TerrainSource terrain) {
        List<Spot> left = new ArrayList<>(all);
        left.sort(Comparator.comparingDouble(Spot::score).reversed());
        Map<Cat, Integer> found = counts(left);
        List<Cat> order = left.stream().map(Spot::cat).distinct().limit(count).sorted(Comparator.comparing(found::get)).toList();
        List<Shot> picked = new ArrayList<>();
        for (Cat cat : order)
            for (Spot s : left) if (s.cat() == cat && tryPick(s, terrain, picked)) break;
        Map<Cat, Integer> n = counts(picked.stream().map(Shot::spot).toList());
        left.removeIf(s -> !far(s, picked));
        while (picked.size() < count && !left.isEmpty()) {
            Spot best = left.stream().max(Comparator.comparingDouble(s -> s.score() * Math.pow(0.8, n.getOrDefault(s.cat(), 0)))).get();
            left.remove(best);
            if (tryPick(best, terrain, picked)) {
                n.merge(best.cat(), 1, Integer::sum);
                left.removeIf(s -> !far(s, picked));
            }
        }
        picked.sort(Comparator.comparingDouble((Shot s) -> s.spot().score()).reversed());
        return picked;
    }

    private static Map<Cat, Integer> counts(List<Spot> spots) {
        Map<Cat, Integer> m = new EnumMap<>(Cat.class);
        for (Spot s : spots) m.merge(s.cat(), 1, Integer::sum);
        return m;
    }

    private static boolean tryPick(Spot s, TerrainSource terrain, List<Shot> picked) {
        if (!far(s, picked)) return false;
        Pose p = camera(terrain, s);
        if (p == null) return false;
        picked.add(new Shot(s, p));
        return true;
    }

    private static boolean far(Spot s, List<Shot> picked) {
        for (Shot q : picked) if (Math.hypot(q.spot().x() - s.x(), q.spot().z() - s.z()) < MIN_SPACING) return false;
        return true;
    }

    /** 0 at v = 0, rising toward 1 with scale ref. */
    private static double sat(double v, double ref) { return v <= 0 ? 0 : 1 - Math.exp(-v / ref); }

    /** Candidates over the region's owned water, at most one per category per stretch of each reach. */
    static void candidates(FinePlan f, int sea, List<Spot> out) {
        Hydrology hy = f.hydrology();
        List<Reach> reaches = f.channels().reaches();
        for (Reach r : reaches) {
            Centerline c = r.line;
            int n = c.size;
            if (n == 0) continue;
            int[] lv = levelsWithEnd(f, r);
            for (int s0 = 0; s0 < n; s0 += STRETCH) {
                Spot[] best = new Spot[Cat.values().length];
                for (int s = s0; s < Math.min(n, s0 + STRETCH); s++) {
                    if (!owned(f, c, s)) continue;
                    double w = c.width[s];
                    if (w >= 4) keep(best, at(Cat.WIDE, c, s, 100 * sat(w - 2, 8)));

                    int half = Math.max(12, (int) Math.round(3 * w));
                    if (w >= 3 && s - half >= 0 && s + half < n) {
                        double chord = Math.hypot(c.x[s + half] - c.x[s - half], c.z[s + half] - c.z[s - half]);
                        double sinuosity = 2.0 * half / Math.max(1, chord);
                        if (sinuosity >= 1.15) keep(best, at(Cat.BEND, c, s, 100 * sat(sinuosity - 1, 0.4) * sat(w, 6)));
                    }

                    // Level drop over the next 12 samples, the terminal level counting as one more sample.
                    int e = Math.min(lv.length - 1, s + 12), drop = lv[s] - lv[e];
                    if (drop >= 4) {
                        int mid = s, halfway = lv[s] - drop / 2;
                        while (mid < Math.min(n - 1, e) && lv[mid] > halfway) mid++;
                        keep(best, at(Cat.FALL, c, mid, 100 * sat(drop, 8) * (0.4 + 0.6 * sat(w, 4))));
                    }

                    int elev = c.level[s] - sea;
                    if (elev >= 30 && s >= 16 && s + 16 < n) {
                        double slope = (c.level[s - 16] - c.level[s + 16]) / 32.0;
                        if (slope >= 0.05) keep(best, at(Cat.MOUNTAIN, c, s, 100 * sat(elev, 60) * sat(slope, 0.12)));
                    }
                }
                for (Spot b : best) if (b != null) out.add(b);
            }
            if (r.end == Reach.End.SEA && owned(f, c, n - 1)) out.add(at(Cat.MOUTH, c, n - 1, 100 * sat(c.width[n - 1], 8)));
            if (r.start == Reach.Start.JUNCTION && r.upstream.size() >= 2 && owned(f, c, 0)) {
                double[] widths = new double[r.upstream.size()];
                for (int k = 0; k < widths.length; k++) {
                    Centerline u = reaches.get(r.upstream.get(k)).line;
                    widths[k] = u.size > 0 ? u.width[u.size - 1] : 0;
                }
                java.util.Arrays.sort(widths);
                double second = widths[widths.length - 2];
                out.add(at(Cat.CONFLUENCE, c, 0, 100 * sat(second, 5) * (0.5 + 0.5 * sat(c.width[0], 8))));
            }
            if (r.start == Reach.Start.LAKE_OUTLET && owned(f, c, 0)) {
                Lake l = hy.lakes.get(r.startTarget);
                if (l.kind == Lake.Kind.OPEN) {
                    double score = 100 * sat(Math.sqrt(l.area()), 40) * (0.5 + 0.5 * sat(c.width[0], 6));
                    Spot s = at(Cat.LAKE, c, 0, score);
                    out.add(new Spot(Cat.LAKE, s.x(), s.z(), s.fx(), s.fz(), l.level, s.width(), l.level - hy.height[l.lowest], score));
                }
            }
        }
    }

    private static void keep(Spot[] best, Spot s) {
        int k = s.cat().ordinal();
        if (best[k] == null || s.score() > best[k].score()) best[k] = s;
    }

    private static Spot at(Cat cat, Centerline c, int s, double score) {
        double l = Math.max(1e-6, Math.hypot(c.tx[s], c.tz[s]));
        return new Spot(cat, c.x[s], c.z[s], c.tx[s] / l, c.tz[s] / l, c.level[s], c.width[s], c.depth[s], score);
    }

    /** Water level per sample, plus the level the reach ends on (junction, lake, sea, water, pin) when there is one. */
    private static int[] levelsWithEnd(FinePlan f, Reach r) {
        List<Reach> reaches = f.channels().reaches();
        Integer end = switch (r.end) {
            case JUNCTION -> reaches.get(r.endTarget).line.size > 0 ? reaches.get(r.endTarget).line.level[0] : null;
            case LAKE -> f.hydrology().lakes.get(r.endTarget).holdsWater() ? f.hydrology().lakes.get(r.endTarget).level : null;
            case SEA, WATER, PIN -> r.endLevel;
            case SINK -> null;
        };
        int n = r.line.size;
        int[] lv = java.util.Arrays.copyOf(r.line.level, end == null ? n : n + 1);
        if (end != null) lv[n] = end;
        return lv;
    }

    private static boolean owned(FinePlan f, Centerline c, int s) {
        Window w = f.water().window;
        int x = (int) Math.floor(c.x[s]), z = (int) Math.floor(c.z[s]);
        return w.contains(x, z) && f.hydrology().in.owned()[w.index(x, z)];
    }

    /**
     * Camera beside the channel, perpendicular to the flow (up to 30 degrees off), 25 to 45 blocks back and 12 to 40
     * above the water surface, on the side with lower ground when that side has a clear view. A pose needs ground
     * at least 2 blocks below it over the 5 x 5 columns around it and a sight line above the ground up to the near bank.
     * Ground is vanilla's terrain step (before carving and features), with CANOPY blocks of room for trees. Null when
     * no pose works.
     */
    static Pose camera(TerrainSource terrain, Spot s) {
        int cx = (int) Math.floor(s.x()), cz = (int) Math.floor(s.z());
        TerrainTile t = terrain.sample(cx - TILE, cz - TILE, 2 * TILE + 1, 2 * TILE + 1);
        double surface = s.level() + 1, half = s.width() / 2;
        double px = -s.fz(), pz = s.fx();
        double[] ground = new double[2];
        for (int side = 0; side < 2; side++) {
            int sign = side == 0 ? 1 : -1, cnt = 0;
            for (double d = half + 3; d <= 45; d += 2) { ground[side] += ground(t, s.x() + sign * px * d, s.z() + sign * pz * d); cnt++; }
            ground[side] /= Math.max(1, cnt);
        }
        Pose best = null;
        double bestCost = Double.MAX_VALUE;
        for (int side = 0; side < 2; side++) {
            int sign = side == 0 ? 1 : -1;
            boolean low = ground[side] <= ground[1 - side];
            for (int ang = -30; ang <= 30; ang += 15) {
                double a = Math.toRadians(ang), ca = Math.cos(a), sa = Math.sin(a);
                double dx = sign * (px * ca - pz * sa), dz = sign * (px * sa + pz * ca);
                for (int dist = 25; dist <= 45; dist += 5) {
                    double x = s.x() + dx * dist, z = s.z() + dz * dist;
                    int g = Integer.MIN_VALUE;
                    for (int oz = -2; oz <= 2; oz++) for (int ox = -2; ox <= 2; ox++) g = Math.max(g, ground(t, x + ox, z + oz));
                    for (int h = 12; h <= 40; h++) {
                        double y = surface + h;
                        if (g + 1 > y - 2) continue;
                        if (!clear(t, x, y + EYE, z, s.x(), surface, s.z(), half + 2)) continue;
                        double cost = (low ? 0 : 15) + Math.abs(ang) / 5.0 + Math.abs(dist - 35) / 3.0 + (h - 12) * 0.5;
                        if (cost < bestCost) {
                            double hx = s.x() - x, hz = s.z() - z;
                            double yaw = Math.toDegrees(Math.atan2(-hx, hz));
                            double pitch = Math.toDegrees(Math.atan2(y + EYE - surface, Math.hypot(hx, hz)));
                            best = new Pose(x, y, z, yaw, pitch);
                            bestCost = cost;
                        }
                        break;
                    }
                }
            }
        }
        return best;
    }

    /** Room left for trees, which the terrain step does not have yet: most vanilla trees are under 9 blocks. */
    private static final int CANOPY = 9;

    /** Highest solid or terrain water block of the column plus room for a tree on land; outside the tile a wall. */
    private static int ground(TerrainTile t, double x, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        if (!t.contains(bx, bz)) return Short.MAX_VALUE;
        int i = t.index(bx, bz);
        return t.waterTop[i] >= t.top[i] ? t.waterTop[i] : t.top[i] + CANOPY;
    }

    /** Sight line from the eye to the target passes above every column until {@code stop} blocks from the target. */
    private static boolean clear(TerrainTile t, double ex, double ey, double ez, double tx, double ty, double tz, double stop) {
        double len = Math.hypot(tx - ex, tz - ez);
        for (double d = 0; d < len - stop; d += 0.5) {
            double f = d / len;
            double y = ey + (ty - ey) * f;
            if (ground(t, ex + (tx - ex) * f, ez + (tz - ez) * f) + 1 > y - 0.5) return false;
        }
        return true;
    }
}
