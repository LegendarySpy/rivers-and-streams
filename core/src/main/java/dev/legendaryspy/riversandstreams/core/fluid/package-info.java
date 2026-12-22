/**
 * Vanilla 26.4.1 water, reimplemented over the core block vocabulary, so the carver can write water that the game
 * never needs to fix.
 *
 * <p>{@link dev.legendaryspy.riversandstreams.core.fluid.WaterSim} offers three things: the rule layer ({@code newLiquid}, {@code tick}),
 * the exact fixed-point check ({@code countUnstable}, {@code unstable}) and the steady-state solver
 * ({@code simulate}). Everything is read from {@code net.minecraft.world.level.material.FlowingFluid},
 * {@code WaterFluid}, {@code LiquidBlock} and {@code LevelTicks}; the method names below are theirs.
 *
 * <h2>Block model</h2>
 *
 * Vanilla has ten water states: source, flowing with amount 1..7, and falling, which is the non-source state with
 * amount 8 ({@code FlowingFluid.isFalling}: {@code !SOURCE && getAmount() == 8}). The core bytes
 * {@code flowing(8, false)} and {@code flowing(n, true)} with n below 8 have no vanilla counterpart; they are read
 * as falling and written back as {@link dev.legendaryspy.riversandstreams.core.fluid.WaterSim#FALLING}.
 *
 * <ul>
 * <li>Solid materials and {@code WOODY}: a full collision shape. {@code canPassThroughWall} is false
 *     ({@code targetShape == Shapes.block()}), so water neither enters nor counts them as a hole, and
 *     {@code BlockState.isSolid()} is true, so they can sit under a new source.
 * <li>Air and {@code PLANT}: in the block tag {@code washed_away_by_fluids} ({@code canHoldAnyFluid}) with no
 *     collision shape. Water enters; {@code spreadTo} destroys a plant first. Not solid.
 * <li>{@code Material.POWDER_SNOW}: the one solid material that is not solid for water. It is in
 *     {@code washed_away_by_fluids} and its collision shape is empty for anything but an entity, so it is modelled
 *     exactly like a plant.
 * <li>{@code LAVA}: modelled as a wall that is not solid. In vanilla lava is in {@code washed_away_by_fluids} and
 *     water replaces tall lava from above ({@code LavaFluid.canBeReplacedWith}); lava touching water turns to
 *     obsidian or cobblestone on its next block update ({@code LiquidBlock.shouldSpreadLiquid}). Neither is
 *     modelled, so lava must never be left touching generated water.
 * </ul>
 *
 * Not modelled, because the vocabulary cannot say it: water with blue ice beside it turns into brittle ice when it
 * is placed or a neighbour changes ({@code LiquidBlock.shouldSpreadLiquid}: a horizontal neighbour
 * {@code is(Blocks.BLUE_ICE)}); plants that pop off when their support changes; waterlogged blocks (to vanilla
 * they are sources that cannot be entered, so an adapter should present them as sources). Below {@code minY} is
 * treated as solid and above {@code maxY} as air.
 *
 * <h2>The rules</h2>
 *
 * <ol>
 * <li>Sources never change. {@code FlowingFluid.tick} recomputes a cell only when {@code !fluidState.isSource()}.
 * <li>Any other water cell takes the state {@code getNewLiquid} gives it, in this order: a source when
 *     {@code neighbourSources >= 2 && canConvertToSource(level)} and
 *     {@code belowState.isSolid() || isSourceBlockOfThisType(belowFluid)}; else falling when the cell above holds
 *     water; else {@code highestNeighbor - getDropOff(level)} (drop-off 1, a falling neighbour counts as 8); and
 *     nothing when that is zero or less. Conversion is checked before falling.
 * <li>Spreading only ever fills cells that hold no water. {@code WaterFluid.canBeReplacedWith} is
 *     {@code direction == DOWN && !other.is(FluidTags.WATER)}, which is false for water onto water, and
 *     {@code getSpread} keeps a direction only when the target {@code canBeReplacedWith} the new fluid. The filled
 *     cell gets {@code getNewLiquid} of its own position, which can be a source at once.
 * <li>Down comes first. In {@code spread}, when the cell below can be entered and replaced, water goes down and the
 *     tick ends; it also goes sideways only when {@code sourceNeighborCount(level, pos) >= 3}.
 * <li>Otherwise it goes sideways only when {@code fluidState.isSource() || !isWaterHole(...)}.
 *     {@code isWaterHole} is true when the cell below holds any water or could hold it. So flowing or falling water
 *     standing on water or over open space never spreads sideways; a source always tries.
 * <li>{@code spreadToSides} needs {@code getAmount() - getDropOff() > 0} (falling spreads as 7). {@code getSpread}
 *     keeps the directions with the smallest slope distance: 0 for a target that is itself a water hole, else
 *     {@code getSlopeDistance}, which walks up to {@code getSlopeFindDistance} = 4 further cells that water can
 *     enter (not sources, not walls) and returns the step count to the first hole, 1000 if none. Existing flowing
 *     water competes like air and can win, in which case nothing new is filled.
 * <li>Water moves only through faces, never diagonally: every rule above looks at the four horizontal neighbours
 *     and the cells straight above and below.
 * </ol>
 *
 * <h2>Geometry the planner can rely on</h2>
 *
 * W is the surface of the lower pool, sources throughout.
 *
 * <p><b>One-block step.</b> Look at each air cell at W+1 that stands on a lower-pool source and count the sources
 * among its four horizontal neighbour cells at W+1 (a neighbouring column whose surface is higher still counts).
 * <ul>
 * <li>None: stays air, whatever flowing water is beside it (rule 5).
 * <li>Exactly one: becomes amount 7 and stays. The steady state of a straight step is one row of amount 7 on the
 *     first row of the lower pool, and nothing else.
 * <li>Two or more: becomes a source (rule 2; the pool below is a source), and that new source can give its own
 *     neighbours two. A boundary with an inner corner fills its bounding rectangle; a diagonal (staircase)
 *     boundary re-forms after every conversion, so the upper level creeps across the whole lower pool; a lower
 *     column between two upper pools fills.
 * </ul>
 * So a step must be a straight line along x or z from bank to bank. Steps may sit on consecutive columns. With the
 * game rule {@code water_source_conversion} off the two-source
 * case gives amount 7 as well; a layout that is a fixed point with the rule on is still one with it off.
 *
 * <p><b>Fall.</b> A drop of two or more: the cell beside the lip at lip level becomes amount 7 (it is a water
 * hole, slope distance 0), every cell below it down to the pool is falling water, and the pool is untouched. A
 * lip with an inner corner does not convert, because the cell under the amount 7 is falling water, neither solid
 * nor a source. The lowest falling cell must stand on water; on a solid block it spreads sideways at amount 7.
 *
 * <p><b>Banks.</b>
 * <ul>
 * <li>Every source: the cell below is solid or water, and each horizontal neighbour at its level is a source, a
 *     wall, or a spill cell (a cell over water or over the open drop). A source next to open ground can wet it.
 * <li>Spill cells and falling cells need no banks at all: rule 5 stops them spreading, so the sides of the amount 7
 *     row and the whole falling column may face open air or cave mouths. Only the landing matters.
 * <li>The lower pool needs banks to its own level W only, also beside the amount 7 row.
 * <li>A bank that an upper source faces must reach the upper level. If it only reaches W, the source puts amount
 *     7 on top of it.
 * </ul>
 * Invariant I6 (every neighbour of a water block is water or holds water) is therefore sufficient but not
 * necessary: spill rows and falling columns break it on purpose and are still fixed points.
 *
 * <p><b>Flowing water on a source pool</b> does not spread sideways (rule 5) and does not drain while its feeding
 * neighbour stays. It only changes by converting to a source when it touches two sources.
 *
 * <h2>Tick order</h2>
 *
 * Every water tick has the same delay ({@code WaterFluid.getTickDelay} = 5) and {@code LevelTicks} runs ticks by
 * trigger time, then by the order they were scheduled, across all chunks, so ticks run in batches, first scheduled
 * first. A position holds at most one pending tick ({@code LevelChunkTicks.schedule}), but the whole batch is
 * drained before it runs, so a cell of the running batch can be scheduled again. A block change schedules the
 * changed cell if it is now water ({@code LiquidBlock.onPlace}), then its water neighbours west, east, down, up,
 * north, south ({@code neighborChanged} in {@code NeighborUpdater.UPDATE_ORDER}); side spreads are written north,
 * south, west, east (an {@code EnumMap}). {@code simulate} reproduces all of this and starts with every water cell
 * of the patch scheduled in y, z, x order. Against vanilla's own code it gives identical blocks after every batch
 * (terrain-mc {@code VanillaWaterDifferentialTest}).
 *
 * <p>Where the game can differ: the ticks it has pending when it starts (blocks placed in another order or over
 * several game ticks, a neighbouring chunk loading later), more than 65536 fluid ticks due in one game tick, and
 * anything outside the block model above. Order cannot matter for a layout that is already a fixed point, which is
 * all the carver writes: no tick changes anything, in any order. It can matter while water is still moving,
 * because spreading is history dependent: a source that converts earlier blocks a slope search that would have
 * passed through flowing water, and water that reached a cell by an old shortest slope stays there as long as a
 * neighbour feeds it. The step and fall layouts above do not depend on order: sources never change, an amount 7
 * spill cell depends only on the source beside it, and a falling cell only on the water above it.
 */
package dev.legendaryspy.riversandstreams.core.fluid;
