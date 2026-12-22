package dev.legendaryspy.riversandstreams.core.fluid;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import dev.legendaryspy.riversandstreams.core.world.Block;
import dev.legendaryspy.riversandstreams.core.world.VoxelVolume;

/**
 * Exact layouts derived from vanilla 26.4.1 {@code FlowingFluid}. See {@link Layout} for the picture format: layers
 * top first, rows north to south, S source, 1..7 flowing amount, F falling.
 */
class WaterSimTest {
    private final WaterSim sim = new WaterSim();

    /** Runs to convergence and requires the exact layout, that it is a fixed point, and that nothing left the patch. */
    private void settles(String start, String expected) {
        VoxelVolume v = Layout.parse(start);
        SimResult r = sim.simulate(v, Box.of(v), 100);
        assertEquals(Layout.picture(expected), Layout.render(v));
        assertTrue(r.converged());
        assertEquals(0, r.outsideSpreads());
        assertEquals(0, sim.countUnstable(v, Box.of(v)));
    }

    private void stable(String layout) {
        VoxelVolume v = Layout.parse(layout);
        assertEquals(0, sim.countUnstable(v, Box.of(v)));
        SimResult r = sim.simulate(v, Box.of(v), 100);
        assertEquals(new SimResult(0, 1, r.ticks(), true, 0), r);
        assertEquals(Layout.picture(layout), Layout.render(v));
    }

    private String after(String start, int steps) {
        VoxelVolume v = Layout.parse(start);
        sim.simulate(v, Box.of(v), steps);
        return Layout.render(v);
    }

    private int unstable(String layout) {
        VoxelVolume v = Layout.parse(layout);
        return sim.countUnstable(v, Box.of(v));
    }

    /** A corner in a step: vanilla fills it with a new source, a planned river keeps running water there. */
    @Test void plannedRiversNeverRiseAboveTheirSurface() {
        VoxelVolume v = new VoxelVolume(0, 0, 4, 4, 0, 4, Block.solid(dev.legendaryspy.riversandstreams.core.world.Material.STONE));
        for (int z = 1; z < 3; z++)
            for (int x = 1; x < 3; x++) {
                v.set(x, 1, z, Block.SOURCE);
                v.set(x, 2, z, x == 2 && z == 2 ? Block.AIR : Block.SOURCE);
                v.set(x, 3, z, Block.AIR);
            }
        assertEquals(Block.SOURCE, sim.newLiquid(v, 2, 2, 2));
        WaterSim planned = new WaterSim((x, z) -> dev.legendaryspy.riversandstreams.core.plan.Column.pack(dev.legendaryspy.riversandstreams.core.plan.WaterPlan.CHANNEL,
            x == 2 && z == 2 ? 1 : 2, 0, 0, 0));
        assertEquals(Block.flowing(7, false), planned.newLiquid(v, 2, 2, 2));
    }

    // ---------------------------------------------------------------- pools and spreading

    @Test void flatPoolOfSourcesIsStable() {
        stable("""
            ......
            ......
            ......
            ......

            ######
            #SSSS#
            #SSSS#
            ######

            ######
            #SS###
            #SS###
            ######
            """);
    }

    @Test void sourceInACorridorMakesASevenBlockRun() {
        String start = """
            ###########
            #S........#
            ###########

            ###########
            ###########
            ###########
            """;
        assertEquals(1, unstable(start));
        settles(start, """
            ###########
            #S7654321.#
            ###########

            ###########
            ###########
            ###########
            """);
    }

    @Test void sourceOnAnOpenFloorSpreadsADiamond() {
        String floor = "\n" + "#################\n".repeat(17);
        String air = ".................\n";
        settles(air.repeat(8) + "........S........\n" + air.repeat(8) + floor, """
            .................
            ........1........
            .......121.......
            ......12321......
            .....1234321.....
            ....123454321....
            ...12345654321...
            ..1234567654321..
            .1234567S7654321.
            ..1234567654321..
            ...12345654321...
            ....123454321....
            .....1234321.....
            ......12321......
            .......121.......
            ........1........
            .................
            """ + floor);
    }

    /** The slope search reaches a hole up to 4 steps beyond the cell next to the water, and only that way gets water. */
    @Test void waterRunsOnlyTowardAHoleInReach() {
        settles("""
            #########
            #.......#
            #S......#
            #.......#
            #########

            #########
            #########
            ######.##
            #########
            #########

            #########
            #########
            #########
            #########
            #########
            """, """
            #########
            #.......#
            #S76543.#
            #.......#
            #########

            #########
            #########
            ######F##
            #########
            #########

            #########
            #########
            #########
            #########
            #########
            """);
    }

    @Test void holeOutOfReachDoesNotSteerTheFirstSpread() {
        VoxelVolume v = Layout.parse("""
            ##########
            #........#
            #S.......#
            #........#
            ##########

            ##########
            ##########
            #######.##
            ##########
            ##########
            """);
        byte seven = Block.flowing(7, false);
        assertEquals(new WaterTick(Block.SOURCE, Block.AIR, seven, seven, Block.AIR, seven), sim.tick(v, 1, 1, 2));
    }

    @Test void flowWithoutSupportDrains() {
        settles("""
            ###########
            #7654321..#
            ###########

            ###########
            ###########
            ###########
            """, """
            ###########
            #.........#
            ###########

            ###########
            ###########
            ###########
            """);
    }

    @Test void waterDoesNotPassDiagonalGaps() {
        stable("""
            #####
            #S#.#
            ##..#
            #####

            #####
            #####
            #####
            #####
            """);
    }

    @Test void washedAwayBlocksAreReplacedAndTheRestBlock() {
        settles("""
            #########
            #Sp.o.pp#
            ###p#####
            #########

            #########
            #####p###
            #########
            #########

            #########
            #########
            #########
            #########
            """, """
            #########
            #S7654pp#
            ###p#####
            #########

            #########
            #####F###
            #########
            #########

            #########
            #########
            #########
            #########
            """);
        stable("""
            #####
            wSL.#
            #####

            #####
            #####
            #####
            """);
    }

    // ---------------------------------------------------------------- steps

    private static final String STEP = """
        #########
        #SSS....#
        #SSS....#
        #SSS....#
        #########

        #########
        ####SSSS#
        ####SSSS#
        ####SSSS#
        #########
        """;

    @Test void straightStepGivesOneRowOfSevens() {
        assertEquals(3, unstable(STEP));
        settles(STEP, """
            #########
            #SSS7...#
            #SSS7...#
            #SSS7...#
            #########

            #########
            ####SSSS#
            ####SSSS#
            ####SSSS#
            #########
            """);
    }

    /** Flowing water over water never spreads sideways, so the lower pool needs banks only to its own level. */
    @Test void stepStaysPutWhenTheLowerPoolIsWiderWithLowBanks() {
        settles("""
            ####.....
            #SSS.....
            #SSS.....
            ####.....

            ####SSSS#
            ####SSSS#
            ####SSSS#
            ####SSSS#
            """, """
            ####.....
            #SSS7....
            #SSS7....
            ####.....

            ####SSSS#
            ####SSSS#
            ####SSSS#
            ####SSSS#
            """);
    }

    /** An upper source facing a bank that is only as high as the lower pool puts water on the bank top. */
    @Test void upperSourceFacingALowBankWetsIt() {
        settles("""
            #########
            #SSS....#
            #SSS....#
            #SSS....#
            #########

            #########
            #########
            ####SSSS#
            #########
            #########
            """, """
            #########
            #SSS7...#
            #SSS7...#
            #SSS7...#
            #########

            #########
            #########
            ####SSSS#
            #########
            #########
            """);
    }

    @Test void tributaryJoiningFromTheSideIsAStraightStep() {
        settles("""
            #########
            ###SSS###
            ###SSS###
            #.......#
            #.......#
            #########

            #########
            #########
            #########
            #SSSSSSS#
            #SSSSSSS#
            #########
            """, """
            #########
            ###SSS###
            ###SSS###
            #..777..#
            #.......#
            #########

            #########
            #########
            #########
            #SSSSSSS#
            #SSSSSSS#
            #########
            """);
    }

    @Test void stepsOneBlockApartCascade() {
        settles("""
            ########
            #SS....#
            ########

            ########
            ###S...#
            ########

            ########
            ####SSS#
            ########
            """, """
            ########
            #SS7...#
            ########

            ########
            ###S7..#
            ########

            ########
            ####SSS#
            ########
            """);
    }

    // ---------------------------------------------------------------- source conversion

    private static final String CONCAVE_CORNER = """
        ########
        #SSSSSS#
        #SSSSSS#
        #SSS...#
        #SSS...#
        #SSS...#
        ########

        ########
        ########
        ########
        ####SSS#
        ####SSS#
        ####SSS#
        ########
        """;

    /** A lower column with two upper source neighbours becomes a source, which gives its neighbours two in turn. */
    @Test void concaveCornerConvertsAndCascades() {
        assertEquals(Layout.picture("""
            ########
            #SSSSSS#
            #SSSSSS#
            #SSSSSS#
            #SSSS..#
            #SSSS..#
            ########

            ########
            ########
            ########
            ####SSS#
            ####SSS#
            ####SSS#
            ########
            """), after(CONCAVE_CORNER, 1));
        settles(CONCAVE_CORNER, """
            ########
            #SSSSSS#
            #SSSSSS#
            #SSSSSS#
            #SSSSSS#
            #SSSSSS#
            ########

            ########
            ########
            ########
            ####SSS#
            ####SSS#
            ####SSS#
            ########
            """);
    }

    @Test void lowerColumnBetweenTwoUpperPoolsFillsUp() {
        settles("""
            #######
            #SS.SS#
            #######

            #######
            ###S###
            #######
            """, """
            #######
            #SSSSS#
            #######

            #######
            ###S###
            #######
            """);
    }

    private static final String DIAGONAL = """
        ########
        #SSSSSS#
        #SSSSS.#
        #SSSS..#
        #SSS...#
        #SS....#
        #S.....#
        ########

        ########
        ########
        ######S#
        #####SS#
        ####SSS#
        ###SSSS#
        ##SSSSS#
        ########
        """;

    /** Every inner corner of a staircase boundary converts, leaving a new staircase: the front never stops. */
    @Test void diagonalStepBoundaryCascadesAcrossTheLowerPool() {
        assertEquals(Layout.picture("""
            ########
            #SSSSSS#
            #SSSSSS#
            #SSSSS.#
            #SSSS..#
            #SSS...#
            #SS....#
            ########

            ########
            ########
            ######S#
            #####SS#
            ####SSS#
            ###SSSS#
            ##SSSSS#
            ########
            """), after(DIAGONAL, 1));
        settles(DIAGONAL, """
            ########
            #SSSSSS#
            #SSSSSS#
            #SSSSSS#
            #SSSSSS#
            #SSSSSS#
            #SSSSSS#
            ########

            ########
            ########
            ######S#
            #####SS#
            ####SSS#
            ###SSSS#
            ##SSSSS#
            ########
            """);
    }

    @Test void newLiquidFollowsVanilla() {
        VoxelVolume v = Layout.parse("""
            .......
            ..7....
            .......

            #######
            #S.S#F.
            #######

            #######
            ##.S#..
            #######
            """);
        // Two source neighbours convert only over a solid block or a source, and conversion beats falling.
        assertEquals(WaterSim.FALLING, sim.newLiquid(v, 2, 1, 1));
        v.set(2, 0, 1, Layout.STONE);
        assertEquals(Block.SOURCE, sim.newLiquid(v, 2, 1, 1));
        v.set(2, 0, 1, Block.SOURCE);
        assertEquals(Block.SOURCE, sim.newLiquid(v, 2, 1, 1));
        v.set(2, 0, 1, Block.flowing(7, false));
        assertEquals(WaterSim.FALLING, sim.newLiquid(v, 2, 1, 1));
        // With nothing above, the highest neighbour less one.
        v.set(2, 2, 1, Block.AIR);
        assertEquals(Block.flowing(7, false), sim.newLiquid(v, 2, 1, 1));
        v.set(3, 1, 1, Block.flowing(4, false));
        v.set(1, 1, 1, Block.flowing(2, false));
        assertEquals(Block.flowing(3, false), sim.newLiquid(v, 2, 1, 1));
        // Falling water counts as amount 8 for its neighbours; nothing near means no water.
        assertEquals(Block.flowing(7, false), sim.newLiquid(v, 6, 1, 1));
        assertEquals(Block.AIR, sim.newLiquid(v, 6, 0, 1));
    }

    // ---------------------------------------------------------------- falls

    private static final String FALL = """
        #######
        #SS...#
        #######

        #######
        ###...#
        #######

        #######
        ###...#
        #######

        #######
        ###...#
        #######

        #######
        ###...#
        #######

        #######
        ###SSS#
        #######
        """;

    @Test void fiveBlockFallIntoAPool() {
        assertEquals(1, unstable(FALL));
        settles(FALL, """
            #######
            #SS7..#
            #######

            #######
            ###F..#
            #######

            #######
            ###F..#
            #######

            #######
            ###F..#
            #######

            #######
            ###F..#
            #######

            #######
            ###SSS#
            #######
            """);
    }

    @Test void twoBlockDrop() {
        settles("""
            ########
            #SS....#
            ########

            ########
            ###....#
            ########

            ########
            ###SSSS#
            ########
            """, """
            ########
            #SS7...#
            ########

            ########
            ###F...#
            ########

            ########
            ###SSSS#
            ########
            """);
    }

    @Test void fallingWaterBesideOpenAirDoesNotSpreadSideways() {
        settles("""
            #######
            #SS...#
            #######
            #######

            #######
            ###...#
            ###...#
            #######

            #######
            ###...#
            ###...#
            #######

            #######
            ###SSS#
            ###SSS#
            #######
            """, """
            #######
            #SS7..#
            #######
            #######

            #######
            ###F..#
            ###...#
            #######

            #######
            ###F..#
            ###...#
            #######

            #######
            ###SSS#
            ###SSS#
            #######
            """);
    }

    /** Without a pool under it the falling column lands on a solid block and spreads from there. */
    @Test void fallOntoDryGroundSpreads() {
        settles("""
            #########
            #SS.....#
            #########

            #########
            ###.....#
            #########

            #########
            #########
            #########
            """, """
            #########
            #SS7....#
            #########

            #########
            ###F7654#
            #########

            #########
            #########
            #########
            """);
    }

    /** At a lip there is no solid block or source under the spill, so a concave lip does not convert. */
    @Test void concaveLipOverAFallDoesNotConvert() {
        settles("""
            ######
            #SSS##
            #SS..#
            #SS..#
            ######

            ######
            ######
            ###..#
            ###..#
            ######

            ######
            ######
            ###SS#
            ###SS#
            ######
            """, """
            ######
            #SSS##
            #SS7.#
            #SS7.#
            ######

            ######
            ######
            ###F.#
            ###F.#
            ######

            ######
            ######
            ###SS#
            ###SS#
            ######
            """);
    }

    @Test void holeInAPoolFloorFillsWithFallingWater() {
        settles("""
            #####
            #SSS#
            #SSS#
            #SSS#
            #####

            #####
            #####
            ##.##
            #####
            #####

            #####
            #####
            #####
            #####
            #####
            """, """
            #####
            #SSS#
            #SSS#
            #SSS#
            #####

            #####
            #####
            ##F##
            #####
            #####

            #####
            #####
            #####
            #####
            #####
            """);
    }

    /** Water that spreads down also spreads sideways only with three or more source neighbours. */
    @Test void spreadingDownSpreadsSidewaysOnlyWithThreeSourceNeighbours() {
        byte seven = Block.flowing(7, false);
        VoxelVolume three = Layout.parse("""
            #####
            ##S##
            #SSS#
            ##.##
            #####

            #####
            #####
            ##.##
            ##.##
            #####
            """);
        assertEquals(new WaterTick(Block.SOURCE, WaterSim.FALLING, Block.AIR, seven, Block.AIR, Block.AIR), sim.tick(three, 2, 1, 2));
        VoxelVolume two = three.copy();
        two.set(2, 1, 1, Layout.STONE);
        assertEquals(new WaterTick(Block.SOURCE, WaterSim.FALLING, Block.AIR, Block.AIR, Block.AIR, Block.AIR), sim.tick(two, 2, 1, 2));
    }

    // ---------------------------------------------------------------- simulator contract

    @Test void cellsOutsideThePatchAreNeverWritten() {
        VoxelVolume v = Layout.parse("""
            ###########
            #S........#
            ###########

            ###########
            ###########
            ###########
            """);
        SimResult r = sim.simulate(v, new Box(0, 0, 0, 5, 2, 3), 100);
        assertEquals(Layout.picture("""
            ###########
            #S765.....#
            ###########

            ###########
            ###########
            ###########
            """), Layout.render(v));
        assertTrue(r.converged());
        assertEquals(3, r.changed());
        assertTrue(r.outsideSpreads() > 0);
        assertArrayEquals(new int[]{5, 1, 1}, sim.unstable(v, new Box(0, 0, 0, 5, 2, 3)));
    }

    @Test void stoppingEarlyReportsNotConverged() {
        VoxelVolume v = Layout.parse(STEP);
        assertFalse(sim.simulate(v, Box.of(v), 1).converged());
        assertEquals(new SimResult(0, 1, 24, true, 0), sim.simulate(v, Box.of(v), 1));
    }

    @Test void unstableListsOwnChangesAndSpreadTargetsOnce() {
        VoxelVolume v = Layout.parse("""
            #####
            #S.S#
            #3###
            #####

            #####
            #####
            #####
            #####
            """);
        // The air between the two sources is a target of both; the lone amount 3 should be 7.
        assertArrayEquals(new int[]{2, 1, 1, 1, 1, 2}, sim.unstable(v, Box.of(v)));
    }

    /** Amount 8 without the falling flag and a falling flag on a lower amount are not vanilla states. */
    @Test void nonVanillaWaterBytesReadAsFalling() {
        VoxelVolume v = Layout.parse(FALL);
        sim.simulate(v, Box.of(v), 100);
        v.set(3, 3, 1, Block.flowing(8, false));
        v.set(3, 2, 1, Block.flowing(3, true));
        assertEquals(0, sim.countUnstable(v, Box.of(v)));
    }

    @Test void sixteenCubedStepPatchConvergesFast() {
        VoxelVolume start = channelWithStep();
        VoxelVolume v = start.copy();
        SimResult r = sim.simulate(v, Box.of(v), 100);
        assertTrue(r.converged());
        assertEquals(6, r.changed());
        assertEquals(0, sim.countUnstable(v, Box.of(v)));

        long best = Long.MAX_VALUE;
        for (int round = 0; round < 2000; round++) {
            VoxelVolume copy = start.copy();
            long t0 = System.nanoTime();
            sim.simulate(copy, Box.of(copy), 100);
            best = Math.min(best, System.nanoTime() - t0);
        }
        assertTrue(best < 1_000_000, "16x16x16 patch took " + best + " ns");
    }

    /** A 6-wide, 3-deep channel along x with a 1-block step in the middle, in a 16x16x16 block of stone. */
    static VoxelVolume channelWithStep() {
        VoxelVolume v = new VoxelVolume(0, 0, 16, 16, 0, 16, Layout.STONE);
        v.fill(Layout.STONE);
        for (int x = 0; x < 16; x++)
            for (int z = 5; z < 11; z++) {
                int surface = x < 8 ? 9 : 8;
                for (int y = surface - 2; y < 16; y++) v.set(x, y, z, y <= surface ? Block.SOURCE : Block.AIR);
            }
        return v;
    }
}
