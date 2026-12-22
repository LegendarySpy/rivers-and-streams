package dev.legendaryspy.riversandstreams.lab.render;

import dev.legendaryspy.riversandstreams.core.channel.Reach;
import dev.legendaryspy.riversandstreams.core.grid.Window;
import dev.legendaryspy.riversandstreams.core.plan.Pin;
import dev.legendaryspy.riversandstreams.core.region.Regions;
import dev.legendaryspy.riversandstreams.core.region.RegionPlan;

/** map-seams.png: streams with region borders, pins (green when a stream reaches them, red when orphaned). */
public final class Seams {
    private Seams() {}

    public static Png map(RegionPlan r, Regions grid) {
        Png img = Maps.streams(r.fine().hydrology(), r.fine().water());
        Window w = r.fine().water().window;
        int cell = grid.cell();
        for (int z = w.z0(); z < w.z1(); z++)
            for (int x = w.x0(); x < w.x1(); x++) {
                long here = grid.regionAtBlock(x, z);
                if (here != grid.regionAtBlock(x + 1, z) || here != grid.regionAtBlock(x, z + 1))
                    img.rgb[w.index(x, z)] = 0xffffff;
            }
        for (int k = 0; k < r.pins().size(); k++) {
            Pin pin = r.pins().get(k);
            boolean outlet = pin.upstreamRegion() == r.id();
            final int id = k;
            boolean reached = r.fine().channels().reaches().stream().anyMatch(rc ->
                outlet ? rc.end == Reach.End.PIN && rc.endTarget == id : rc.start == Reach.Start.PIN_INFLOW && rc.startTarget == id);
            int color = reached ? 0x30d060 : 0xff3030;
            for (int dz = -3; dz <= 3; dz++)
                for (int dx = -3; dx <= 3; dx++)
                    if (w.contains(pin.ax() + dx, pin.az() + dz) && Math.abs(dx) + Math.abs(dz) <= 3)
                        img.rgb[w.index(pin.ax() + dx, pin.az() + dz)] = color;
        }
        return img;
    }
}
