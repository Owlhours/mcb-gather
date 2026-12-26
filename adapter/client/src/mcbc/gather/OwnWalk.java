package mcbc.gather;

import mcb.bot.Nav;
import mcb.bot.WalkFollow;
import mcb.bot.WalkGate;
import mcb.bot.WalkPlan;
import mcbc.BotInput;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * (own pathfinder for gathering) Walks the player to a goal with the builder's own route search
 * ({@link WalkPlan} over {@link mcb.bot.Nav}) instead of Baritone. Game thread: {@link #tick} is called once per client tick by
 * GatherRun. Off by default (Baritone walks and mines); {@code -Dmcbc.ownWalk=on} (MCBC_OWN_WALK=on) turns it on.
 * Moves: walk, jump up a block, drop up to 3; no breaking, placing, bridging or swimming (a leg that needs them is not planned).
 */
final class OwnWalk {
    private OwnWalk() { }

    private static final String MODE = OwnModes.WALK;   // (-Dmcbc.ownWalk=on: the own walker; Baritone walks by default)
    /** on, verbose (= on with the [ownwalk] log lines), off (default: Baritone walks). */
    static final boolean ON = "on".equalsIgnoreCase(MODE) || "verbose".equalsIgnoreCase(MODE);

    /** Digging legs (stairs up, a shaft down) on: -Dmcbc.ownDig=on (default on with the walker); off keeps walking and pillaring only. */
    /** Sprint-swim along swim legs (-Dmcbc.swimSprint=off: paddle at the surface with jump held, as before). */
    static final boolean SWIM_SPRINT = !"off".equalsIgnoreCase(System.getProperty("mcbc.swimSprint", "on"));
    static final boolean DIG = !"off".equalsIgnoreCase(System.getProperty("mcbc.ownDig", "on"));
    /** The walk neither breaks nor places a block, and takes no drop that hurts. */
    static boolean handsOff;
    private static BotInput input;
    private static boolean installed;
    /** The goal: a cell and a range, or (xzOnly) a column. */
    private static int gx, gy, gz, range;
    private static boolean xzOnly, active;
    private static WalkPlan.Leg leg;
    private static int idx, replans, stuckT, planT;
    /** Nearest to the goal (sideways) when the replans were last forgiven: 12 replans without 8 blocks of headway end the walk, not 12 on a 1,000-block trip. */
    private static double headway = Double.MAX_VALUE;
    private static double bestD = Double.MAX_VALUE;
    private static boolean arrivedLeg;
    /** The cell steered at (WalkFollow.aim), worked out once per leg cell. */
    private static WalkPlan.Leg aimLeg;
    private static int aimK, aim;
    private static WalkPlan plan;
    private static WalkPlan.World world;
    /** The world lookup and route search the miner plans with (the same tables and lava hazard as the walk). */
    private static mcb.bot.MinePlan mp;
    static mcb.bot.MinePlan minePlan(Minecraft mc) { WalkPlan wp = plan(mc); if (mp == null || mpOf != wp) { mpOf = wp; mp = new mcb.bot.MinePlan(world, wp); } return mp; }   // (another world: another plan)
    private static WalkPlan mpOf;
    private static int stoneId = -1;
    /** For the notes: legs planned / plans failed / replans after a stall / arrivals. */
    static long legs, failed, stalls, arrivals;
    static long ascentsNow() { return ascents; }

    private static final boolean VERBOSE = Boolean.getBoolean("mcbc.verbose") || "verbose".equalsIgnoreCase(MODE);
    static boolean walking() { return active; }
    static boolean pathing() { return active && leg != null; }

    /** To that very cell (range 0 is "at home": within 2.5 of it). */
    static void walkTo(BlockPos p) { start(p.getX(), p.getY(), p.getZ(), -1, false); }
    /** The callers measure the range as a distance (WalkPlan.near): in a square's corner WalkToSite stood 4.24 off, wanting 4, for its whole 4 minutes. Not for getTo: a chest in a wall is reached from where one can stand. */
    private static boolean round;
    /** To a station the hand has to reach: 3 up from the floor is near enough, so the square of getTo, not a distance. */
    static void walkInReach(BlockPos p) { start(p.getX(), p.getY(), p.getZ(), 2, false); }
    static void walkNear(BlockPos p, int r) { start(p.getX(), p.getY(), p.getZ(), r, false); round = r > 0; }
    static void getTo(BlockPos p) { start(p.getX(), p.getY(), p.getZ(), 1, false); }
    static void walkXZ(int x, int z) { start(x, Integer.MIN_VALUE, z, 1, true); }

    private static BlockPos fledAt;
    private static int fleeTurn;
    static void resetFlee() { fledAt = null; fleeTurn = 0; }

    /**
     * Runs from lava or fire at hz: to a cell to stand on about dist blocks off, near the player's own height (a cave's floor, not the
     * surface above it), with no lava or fire beside it, that can be walked to without digging or placing. Straight away from it first,
     * then to the sides; fleeing again from the same place starts with the next of these. Towards it (past it) only when nothing else is
     * left, and a way that runs along lava only when every other has none. False when there is no way at all.
     */
    static boolean runAway(Minecraft mc, BlockPos hz, int dist) {
        var p = mc.player;
        BlockPos at = p.blockPosition();
        fleeTurn = fledAt != null && fledAt.distSqr(at) <= 9 ? fleeTurn + 1 : 0;
        fledAt = at;
        double dx = p.getX() - (hz.getX() + 0.5), dz = p.getZ() - (hz.getZ() + 0.5);
        double away = Math.hypot(dx, dz) < 0.5 ? 0 : Math.atan2(dz, dx);
        WalkPlan wp = plan(mc);
        wp.invalidate();
        wp.clearBlocked();
        wp.now = mc.level.getGameTime();
        wp.blocks = 0; wp.hurtDrop = 0; wp.mineRule = null; wp.pillarRule = null;
        int[] sides = {0, 1, -1, 2, -2}, last = {3, -3, 4};
        BlockPos along = null;
        wp.roundStart = true;   // (one reading of the world for all of them)
        try {
            for (int k = 0; k < 8; k++) {
                double a = away + (k < 5 ? sides[(k + fleeTurn) % 5] : last[k - 5]) * Math.PI / 4;
                BlockPos c = refuge(mc, (int) Math.round(at.getX() + Math.cos(a) * dist), at.getY(), (int) Math.round(at.getZ() + Math.sin(a) * dist));
                if (c == null) continue;
                WalkPlan.Leg l = wp.plan(at.getX(), at.getY(), at.getZ(), c.getX(), c.getY(), c.getZ(), 1);
                if (l == null || !l.arrives) continue;
                boolean digs = false, hot = false;
                for (int i = 1; i < l.length; i++) {
                    if (l.move[i] == Nav.MINE) digs = true;
                    if (i >= 3 && hot(mc, new BlockPos(l.xyz[3 * i], l.xyz[3 * i + 1], l.xyz[3 * i + 2]), 1)) hot = true;   // (the first steps are beside it anyway)
                }
                if (digs) continue;
                if (hot) { if (along == null) along = c; continue; }
                walkNear(c, 1);
                return true;
            }
        } finally { wp.roundStart = false; }
        if (along == null) return false;
        walkNear(along, 1);
        return true;
    }

    /** Lava or fire within r sideways of the cell, from one below it to three above. */
    private static boolean hot(Minecraft mc, BlockPos c, int r) {
        for (BlockPos q : BlockPos.betweenClosed(c.offset(-r, -1, -r), c.offset(r, 3, r))) {
            var s = mc.level.getBlockState(q);
            if (s.getFluidState().is(net.minecraft.tags.FluidTags.LAVA) || s.getBlock() instanceof net.minecraft.world.level.block.BaseFireBlock) return true;
        }
        return false;
    }

    /** The cell of column (x,z) nearest to height y (at most 6 off) one can stand in, with no lava or fire next to it; or null. */
    private static BlockPos refuge(Minecraft mc, int x, int y, int z) {
        if (!mcbc.LocalClient.loaded(mc.level, x, z)) return null;
        for (int i = 0; i <= 12; i++) {
            BlockPos c = new BlockPos(x, y + (i % 2 == 0 ? -i / 2 : (i + 1) / 2), z);
            if (!mcb.gather.WalkBack.canStand(new mcbc.LevelGround(mc.level), new mcb.gather.Cell(c.getX(), c.getY(), c.getZ()))) continue;
            if (!hot(mc, c, 2)) return c;
        }
        return null;
    }

    private static void start(int x, int y, int z, int r, boolean onlyXZ) {
        if (plan != null) plan.invalidate();   // a new walk reads the world afresh (the gather may have mined or placed since)
        boolean same = gx == x && gy == y && gz == z && xzOnly == onlyXZ;
        gx = x; gy = y; gz = z; range = r; xzOnly = onlyXZ;
        active = true; round = false; leg = null; idx = 0; replans = 0; stuckT = 0; bestD = Double.MAX_VALUE; planT = 0; headway = Double.MAX_VALUE;
        // the steps it could not make stay blocked while the gather asks for the same goal again (it re-asks every 2 s after a give-up)
        if (plan != null && !same) { plan.clearBlocked(); plan.newGoal(); snowNo = null; }
    }

    /** A new trip (the way home starts): what was walked on the last one does not count. */
    static void newTrip() { if (plan != null) plan.newGoal(); }

    private static void arrived() { arrivals++; if (plan != null) plan.newGoal(); cancel(); }

    static void cancel() {
        active = false; leg = null;
        // (a door left open behind it is closed on the next tick, if the gather still steers then: closeAfter)
        try { stopDig(Minecraft.getInstance()); } catch (RuntimeException e) { /* nothing */ }
        release();
    }

    private static void release() {
        Minecraft mc = Minecraft.getInstance();
        if (input != null) input.release();
        if (installed && mc.player != null && mc.player.input == input) mc.player.input = new KeyboardInput(mc.options);
        installed = false;
    }

    /** The column to plan from: with the middle past the edge of a ledge that still carries the bot, the block that does (the one most under it). */
    private static int[] held(WalkPlan wp, net.minecraft.client.player.LocalPlayer p, int px, int py, int pz) {
        int[] at = {px, pz};
        if (!p.onGround() || p.isInWater() || wp.standable(px, py, pz)) return at;
        double best = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            double ox = Math.max(0, Math.abs(p.getX() - (px + dx + 0.5)) - 0.5), oz = Math.max(0, Math.abs(p.getZ() - (pz + dz + 0.5)) - 0.5);
            if (ox < 0.3 && oz < 0.3 && ox + oz < best && wp.standable(px + dx, py, pz + dz)) { best = ox + oz; at[0] = px + dx; at[1] = pz + dz; }
        }
        return at;
    }

    private static Object planLevel;

    private static WalkPlan plan(Minecraft mc) {
        if (plan == null || planLevel != mc.level) {   // (another world or dimension: its blocks, not the old one's)
            planLevel = mc.level;
            if (mcb.build.StateInfo.N == 0) mcb.build.StateInfo.init();
            stoneId = Block.getId(Blocks.STONE.defaultBlockState());
            world = (x, y, z) -> {
                var level = mc.level;   // (each time: the client may have joined another world since)
                if (level == null) return stoneId;
                if (y < level.getMinY() || y >= level.getMaxY()) return stoneId;
                if (!mcbc.LocalClient.loaded(level, x, z)) return stoneId;
                return Block.getId(level.getBlockState(new BlockPos(x, y, z)));
            };
            plan = new WalkPlan(world);
            // vines (and the other climbables that are not ladders, scaffolding apart) are rungs: the route search climbs them like a ladder
            // (told to the plan, not written into the tables: the builder uses those too. Lava and powder snow: WalkMarks)
            for (int i = 0; i < mcb.build.StateInfo.N; i++) {
                var st = Block.stateById(i);
                if (st != null && st.is(net.minecraft.tags.BlockTags.CLIMBABLE) && !(st.getBlock() instanceof net.minecraft.world.level.block.LadderBlock)
                    && !(st.getBlock() instanceof net.minecraft.world.level.block.ScaffoldingBlock) && mcb.build.StateInfo.rung[i] == 0) plan.rung(i);
                // (in the Nether a portal is no way through: the walk would end in the other dimension. As GatherBaritone.avoidPortals)
                if (st != null && st.is(Blocks.NETHER_PORTAL) && mc.level.dimension() == net.minecraft.world.level.Level.NETHER) plan.shut(i);
            }
        }
        return plan;
    }

    private static int[] noWayKey;
    private static long noWayAt;

    /** No way from this very cell to this goal: true when that was the answer before too, within a minute. One more try 2 s later (the world may still be
     *  loading), then the walk is given up, and at once when it is asked for again: the caller asks four times, five plans each, 33 s before the same end. */
    private static boolean noWay(int[] key, long now) {
        boolean same = java.util.Arrays.equals(key, noWayKey) && now >= noWayAt && now - noWayAt < 1200;
        if (!same) { noWayKey = key; noWayAt = now; }
        return same;
    }

    /** Once per client tick (game thread). */
    static void tick(Minecraft mc) {
        if (!ON && !OwnMine.FLAG && !handsOff) return;   // (the miner walks with it even when the generic walk is Baritone's; a farm harvest, which sets handsOff, likewise)
        if (!active) { if (installed) release(); closeAfter(mc); return; }
        var p = mc.player;
        if (p == null || mc.level == null) { cancel(); return; }
        if (input == null) input = new BotInput();
        if (p.input != input) { p.input = input; installed = true; }
        int px = p.blockPosition().getX(), py = p.blockPosition().getY(), pz = p.blockPosition().getZ();
        // floating at the surface with the feet just above the water: the swim cell is the water one
        if (!water(mc, px, py, pz) && water(mc, px, py - 1, pz) && p.isInWater()) py--;
        if (ascend(mc, p)) return;
        // a door, gate or trapdoor the walker opened is closed before it goes on (out of reach it could not be closed any more)
        if (closeBehind(mc)) { input.release(); return; }
        if (DIG && snowStep(mc, p, px, pz)) return;
        // goal height for a column goal: the surface the world shows there when loaded, else the player's own level
        int goalY = xzOnly ? columnY(mc, gx, gz, py) : gy;
        double dxg = gx + 0.5 - p.getX(), dzg = gz + 0.5 - p.getZ();
        boolean nearXZ = range < 0 ? Math.abs(dxg) <= 0.5 && Math.abs(dzg) <= 0.5 : range == 0 ? Math.hypot(dxg, dzg) <= 2.5 : Math.abs(dxg) <= range + 0.5 && Math.abs(dzg) <= range + 0.5;
        boolean nearY = range < 0 ? Math.abs(goalY - py) <= 1 && !(handsOff && p.getY() > goalY + 0.5) : range == 0 ? py >= goalY && py <= goalY + 1 : Math.abs(goalY - py) <= range;
        if (round) nearXZ &= WalkPlan.near(px - gx, py - goalY, pz - gz, range);
        if (nearXZ && nearY && p.onGround() && !(gate.busy() && leg != null && idx < leg.length)) {   // (not in a doorway: through it first, and the door closed)
            arrived(); return;
        }
        double left = Math.hypot(dxg, dzg);
        if (headway == Double.MAX_VALUE) headway = left;
        else if (left < headway - 8) { headway = left; replans = 0; }
        if (leg == null || idx >= leg.length) {
            if (VERBOSE && leg != null) { StringBuilder sb = new StringBuilder("[ownwalk] leg done, moves:"); int[] cnt = new int[20]; for (int q = 1; q < leg.length; q++) cnt[leg.move[q]]++; for (int q = 0; q < 20; q++) if (cnt[q] > 0) sb.append(" ").append(q).append("x").append(cnt[q]); mcbc.McbcMod.LOG.info(sb.toString()); }
            if (leg != null && leg.arrives) { arrived(); return; }
            if (planT-- > 0) { input.release(); return; }
            if (!p.onGround() && !p.isInWater() && !onClimbable(mc, p)) { input.release(); return; }   // land first
            long t0 = System.nanoTime();
            WalkPlan wp = plan(mc);
            wp.now = mc.level.getGameTime();   // (the window cache: a window read within 40 ticks nearby is used again)
            wp.blocks = handsOff ? 0 : footingBlocks(p);
            wp.hurtDrop = !handsOff && p.getHealth() >= 16 && mc.level.dimension() != net.minecraft.world.level.Level.NETHER ? 6 : 0;   // a drop of up to 6 (3 damage) only from near full health, and only when nothing else is found
            // (as for Baritone) no digging on a long walk: a shaft down on the way to a far place ends in a cave
            wp.mineRule = DIG && !handsOff && Math.hypot(gx - px, gz - pz) <= 64 ? GatherRules::mineTicks : null;
            // (out of a hole in powder snow it must be able to dig, however far the goal is)
            if (snowHole != null && Math.hypot(snowHole[0] - px, snowHole[2] - pz) > 16) snowHole = null;
            if (DIG && !handsOff && wp.mineRule == null && snowHole != null) wp.mineRule = wp.outOfSnow(GatherRules::mineTicks, snowHole[0], snowHole[1], snowHole[2]);
            wp.pillarRule = (x, y, z) -> BaseGuard.mayPlace(new BlockPos(x, y, z));   // as the base guard allows placements (beside the box, outside the base; a fetching run: never in the build box)
            wp.round = round;
            int[] at = held(wp, p, px, py, pz);
            leg = null;
            int spare = spareFooting(p);
            if (homeward && spare < 4 && wp.blocks >= 4) {
                // everything is gathered: a block put down now is gathered again, a trip of its own (seen: 5 dirt, 6500 ticks). So first a way without them,
                // walked or dug where that is quick (dirt, sand; 26 up through stone by hand took longer than the trip)
                var rule = wp.mineRule; int all = wp.blocks; final int feet = py; final boolean far = rule == null;
                wp.blocks = spare;
                if (DIG) wp.mineRule = (x, y, z) -> { if (far && y < feet) return -1; int t = GatherRules.mineTicks(x, y, z); return t > QUICK_DIG ? -1 : t; };
                leg = wp.plan(at[0], py, at[1], gx, goalY, gz, range);
                wp.blocks = all; wp.mineRule = rule;
            }
            if (leg == null) leg = wp.plan(at[0], py, at[1], gx, goalY, gz, range);
            // shut in under ground with a goal farther off than that, it could never leave (seen: 90 tries at the foot of a closed shaft, the next tree 75
            // blocks off). With no way at all it may dig, but nothing below its feet: no shaft down
            if (leg == null && DIG && wp.mineRule == null) { final int feet = py; wp.mineRule = (x, y, z) -> y < feet ? -1 : GatherRules.mineTicks(x, y, z); leg = wp.plan(at[0], py, at[1], gx, goalY, gz, range); }
            legs++; idx = 1; stuckT = 0; bestD = Double.MAX_VALUE;
            if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] from {},{},{} to {},{},{} range {}: {} ({} cells, arrives {}, {} ms)", px, py, pz, gx, goalY, gz, range, leg == null ? "NO LEG" : "leg", leg == null ? 0 : leg.length, leg != null && leg.arrives, (System.nanoTime() - t0) / 1_000_000);
            if (leg == null && VERBOSE && replans == 2) {
                // what the bot stands in when no leg can be planned (once per walk): 5 x 5 around it, feet-1 .. feet+2
                StringBuilder sb = new StringBuilder("[ownwalk] around " + px + "," + py + "," + pz + ":");
                for (int dy = -1; dy <= 2; dy++) { sb.append(" | y").append(dy).append(':'); for (int dz = -2; dz <= 2; dz++) { sb.append(' '); for (int dx = -2; dx <= 2; dx++) { var st = mc.level.getBlockState(new BlockPos(px + dx, py + dy, pz + dz)); String n = st.isAir() ? "." : st.getBlock().getDescriptionId().replace("block.minecraft.", ""); sb.append(n.length() > 6 ? n.substring(0, 6) : n).append(','); } } }
                BaseGuard bg = BaseGuard.active();
                sb.append(" | guard ").append(bg == null ? "none" : (bg.inBase(px, pz) ? "in base" : "outside base"));
                mcbc.McbcMod.LOG.info(sb.toString());
            }
            if (leg == null) {
                failed++; planT = 40;
                boolean again = noWay(new int[] {px, py, pz, gx, goalY, gz, range}, wp.now);
                if (++replans > 4 || again) cancel(); else input.release();
                return;
            }
            noWayKey = null;
        }
        // a leg of only the start cell: it stands on the leg's end already (an "arrives" leg ends the walk, else plan again next tick)
        if (idx >= leg.length) { if (leg.arrives) { arrived(); } else { leg = null; planT = 20; } input.release(); return; }
        // follow: the next cell of the leg
        int k = idx;
        if (VERBOSE && (++followT % 20) == 0) mcbc.McbcMod.LOG.info("[ownwalk] follow idx {}/{} move {} to {},{},{} at {},{},{} onGround {} water {} stuck {}", idx, leg.length, leg.move[Math.min(idx, leg.length - 1)], leg.xyz[3 * Math.min(idx, leg.length - 1)], leg.xyz[3 * Math.min(idx, leg.length - 1) + 1], leg.xyz[3 * Math.min(idx, leg.length - 1) + 2], px, py, pz, p.onGround(), p.isInWater(), stuckT);
        int tx = leg.xyz[3 * k], ty = leg.xyz[3 * k + 1], tz = leg.xyz[3 * k + 2];
        double cx = tx + 0.5 - p.getX(), cz = tz + 0.5 - p.getZ(), hd = Math.sqrt(cx * cx + cz * cz);
        // reached: over the cell (a drop counts when level with it or below)
        boolean there = hd < 0.35 && p.getY() < ty + (handsOff && range < 0 && k == leg.length - 1 ? 0.6 : 1.2) && (p.onGround() || ty < py || leg.move[k] == Nav.SWIM || leg.move[k] == Nav.LADDER);
        // on a level run of walk steps the corner of the staircase the 4-way search draws is cut: a cell counts as passed a little earlier
        // (any cell up to the one it steers at: going by k at a distance it stood beyond the corner until the 3 s stall, 213 times in one run)
        if (aimLeg != leg || aimK != k) { aimLeg = leg; aimK = k; aim = WalkFollow.aim(leg, k, plan(mc)::cuttable, plan(mc)::leaf); }
        // (in water one deep jump is held and it floats: on that level there counts as on the ground)
        boolean on = p.onGround() || p.isInWater();
        if (on && ty == py) { int m = WalkFollow.passed(leg, k, aim, p.getX(), p.getZ()); if (m >= k) { idx = m + 1; stuckT = 0; bestD = Double.MAX_VALUE; return; } }
        if (leg.move[k] == Nav.PILLAR) there = hd < 0.35 && p.getY() >= ty - 0.15 && p.onGround();
        if (leg.move[k] == Nav.LADDER || leg.move[k] == Nav.SWIM) there = hd < 0.45 && Math.abs(p.getY() - ty) < 0.6;   // on the rung / at the surface of that very cell, not anywhere below it (seen: every vine step was "reached" at the foot of the column)
        if (leg.move[k] == Nav.MINE) there = hd < 0.35 && Math.abs(p.getY() - ty) < 0.45 && p.onGround();   // dug into: standing in the target cell, not merely above it
        if (leg.move[k] == Nav.GATE) there = WalkGate.through(leg, k, p.getX(), p.getY(), p.getZ());
        boolean hold = k == leg.length - 1 && gate.behind();   // (the last step after a gate: until the body is out of it and it is closed)
        if (!hold && (there || hd < 0.6 && py == ty && (p.onGround() || on && leg.move[k] == Nav.WALK) && leg.move[k] != Nav.GATE && leg.move[k] != Nav.PILLAR && leg.move[k] != Nav.MINE)) { idx++; stuckT = 0; bestD = Double.MAX_VALUE; if (idx >= leg.length) { input.release(); } return; }
        // off the leg (pushed, fell, a block changed): plan again from here
        if (Math.abs(px - leg.xyz[3 * (k - 1)]) > 2 && Math.abs(px - tx) > 2 || Math.abs(pz - leg.xyz[3 * (k - 1) + 2]) > 2 && Math.abs(pz - tz) > 2) { if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] off the leg at {},{},{} (next {},{},{} move {})", px, py, pz, tx, ty, tz, leg.move[k]); leg = null; replans++; return; }
        if (WalkGate.needed(world(mc), leg, k) && gateStep(mc, p, k)) return;
        if (leg.move[k] == Nav.MINE) {
            int ax = leg.xyz[3 * (k - 1)], ay = leg.xyz[3 * (k - 1) + 1], az = leg.xyz[3 * (k - 1) + 2];
            if (!(tx == ax && tz == az) && floorLost(mc, tx, ty - 1, tz)) {
                if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] no floor to dig on to at {},{},{} ({}), replan; player {},{},{}", tx, ty - 1, tz, mc.level.getBlockState(new BlockPos(tx, ty - 1, tz)), px, py, pz);
                stopDig(mc); plan(mc).blockEdge(ax, ay, az, tx, ty, tz); plan(mc).invalidate(); leg = null; stuckT = 0; input.release(); return;
            }
            if (px == ax && pz == az || hd < 1.2) {
                boolean acted;
                try { acted = mineStep(mc, p, ax, ay, az, tx, ty, tz); } catch (RuntimeException e) { acted = false; }
                if (acted) { cellsDug++; stuckT = 0; return; }
                if (digging == null && !mineDone(mc, ax, ay, az, tx, ty, tz)) { if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] mine move {},{},{} -> {},{},{} not done, replan; player {},{},{}", ax, ay, az, tx, ty, tz, px, py, pz); plan(mc).blockEdge(ax, ay, az, tx, ty, tz); leg = null; if (++replans > 12) cancel(); return; }
            }
        } else stopDig(mc);
        if (leg.move[k] == Nav.BRIDGE && !mc.level.getBlockState(new BlockPos(tx, ty - 1, tz)).isFaceSturdy(mc.level, new BlockPos(tx, ty - 1, tz), net.minecraft.core.Direction.UP)) {
            int ax = leg.xyz[3 * (k - 1)], ay = leg.xyz[3 * (k - 1) + 1], az = leg.xyz[3 * (k - 1) + 2];
            if (!bridgeStep(mc, p, ax, ay, az, tx, ty, tz)) { if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] no bridge at {},{},{}", tx, ty, tz); leg = null; replans++; }
            else { if (++stuckT > 100) { stalls++; plan(mc).blockEdge(ax, ay, az, tx, ty, tz); leg = null; replans++; stuckT = 0; } }
            return;
        }
        if (leg.move[k] == Nav.PILLAR) {
            if (!pillarStep(mc, p, tx, ty, tz)) { if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] no footing block for the pillar at {},{},{}", tx, ty, tz); leg = null; replans++; }
            else { double d0 = Math.abs(ty - p.getY()); if (d0 < bestD - 0.05) { bestD = d0; stuckT = 0; } else if (++stuckT > 80) { stalls++; leg = null; replans++; stuckT = 0; } }
            return;
        }
        // steer at a cell a few steps ahead on a level run of walks (a straight line across the staircase), else at the next cell
        double ax = cx, az = cz;
        int j = aim;
        if (j > k) { ax = leg.xyz[3 * j] + 0.5 - p.getX(); az = leg.xyz[3 * j + 2] + 0.5 - p.getZ(); }
        float yaw = (float) Math.toDegrees(Math.atan2(-ax, az));
        p.setYRot(p.getYRot() + net.minecraft.util.Mth.wrapDegrees(yaw - p.getYRot()));
        p.setYHeadRot(p.getYRot());
        p.setXRot(pitchWanted);
        pitchWanted = 0f;
        input.release();
        input.forward = true;
        boolean up = leg.move[k] == Nav.JUMP || (leg.move[k] == Nav.MINE && ty > py);
        if (WalkPlan.jumpNow(up, p.onGround(), p.isInWater(), hd)) input.jump = true;
        byte mv = leg.move[k];
        if (mv == Nav.SWIM) {
            // sprint-swimming (the swimming pose: ~3x the paddling speed at the surface); jump only to breathe or to get out onto the bank
            boolean breathe = p.getAirSupply() < p.getMaxAirSupply() * 2 / 3;
            boolean out = ty > p.getBlockY() || k + 1 >= leg.length || leg.move[Math.min(k + 1, leg.length - 1)] != Nav.SWIM;
            input.sprint = SWIM_SPRINT && !out;
            input.jump = !SWIM_SPRINT || breathe || out;
            // the swimming pose needs the head under: look a little down to dip in, a little up when deeper than a block under the surface
            if (SWIM_SPRINT && !out && !breathe) pitchWanted = p.getY() < ty - 1.0 ? -12f : 14f;
        }
        if (mv == Nav.LADDER) {
            input.sprint = false;
            if (ty > p.blockPosition().getY() || p.getY() < ty - 0.2) input.jump = true;   // up a vine or ladder: jump held
            else if (ty < p.blockPosition().getY()) {
                var st = mc.level.getBlockState(new BlockPos(tx, ty, tz));
                if (p.onGround() && st.getBlock() instanceof net.minecraft.world.level.block.LadderBlock) {
                    // it stands on the ladder's own top edge, 3/16 wide: the body falls past it only from the very middle of the cell on, away from the wall
                    var out = st.getValue(net.minecraft.world.level.block.LadderBlock.FACING);
                    steer(p, tx + 0.5 + 0.12 * out.getStepX(), tz + 0.5 + 0.12 * out.getStepZ());
                } else input.forward = hd > 0.5;           // down: let it slide
            }
        }
        if (p.horizontalCollision && p.onGround()) input.jump = true;   // a step the plan did not count (a slab, snow)
        // in water the feet are not on the ground: a step up or out onto the bank is made with jump held (the water jump), never by waiting for onGround
        if (p.isInWater() && ty >= p.getBlockY() && mv != Nav.SWIM) input.jump = true;
        // sprint on a run of walk steps (the next two are walks too); the old test (more than 2.5 to the next cell) was never true: it never sprinted
        if (mv == Nav.WALK) input.sprint = !up && k + 2 < leg.length && leg.move[k + 1] == Nav.WALK && leg.move[k + 2] == Nav.WALK && !p.isInWater();
        // stalled: no gain on the next cell for 3 seconds
        double d = hd + Math.abs(ty - p.getY());
        if (d < bestD - 0.05) { bestD = d; stuckT = 0; } else if (++stuckT > 60) { stalls++; if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] stalled at {},{},{} on the way to {},{},{} (move {})", px, py, pz, tx, ty, tz, leg.move[k]); plan(mc).blockEdge(leg.xyz[3 * (k - 1)], leg.xyz[3 * (k - 1) + 1], leg.xyz[3 * (k - 1) + 2], tx, ty, tz); leg = null; replans++; stuckT = 0; if (replans > 12) cancel(); }
    }

    /** Doors, gates and trapdoors on the way: what to do is decided in core. */
    private static WalkGate gate = new WalkGate();
    /** The world as it is now, not the plan's window. */
    private static WalkPlan.World world(Minecraft mc) { return (x, y, z) -> Block.getId(mc.level.getBlockState(new BlockPos(x, y, z))); }

    /** Step k through a closed door, gate or trapdoor. False: it is a trapdoor and open, the ladder step goes on as usual. */
    private static boolean gateStep(Minecraft mc, net.minecraft.client.player.LocalPlayer p, int k) {
        int ax = leg.xyz[3 * k - 3], ay = leg.xyz[3 * k - 2], az = leg.xyz[3 * k - 1], tx = leg.xyz[3 * k], ty = leg.xyz[3 * k + 1], tz = leg.xyz[3 * k + 2];
        stopDig(mc);
        boolean ladder = leg.move[k] == Nav.LADDER;
        var what = gate.step(world(mc), leg, k, p.getX(), p.getY(), p.getZ(), p.onGround(), p.onClimbable(), p.isSecondaryUseActive(), p.getDeltaMovement().horizontalDistance());
        if (ladder && what == WalkGate.Do.GO) return false;
        input.release();
        switch (what) {
            case STAND -> { steer(p, ax + 0.5, az + 0.5); input.sneak = true; }
            // (a little past the middle; slowly at the end, so as not to run on over an edge behind the door)
            case GO -> { steer(p, tx + 0.5 + 0.1 * (tx - ax), tz + 0.5 + 0.1 * (tz - az)); input.sneak = Math.hypot(tx + 0.5 - p.getX(), tz + 0.5 - p.getZ()) < 0.5; }
            case CLICK -> clickGate(mc, p);
            case SHUT -> {
                if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] the way {},{},{} -> {},{},{} stays shut", ax, ay, az, tx, ty, tz);
                stalls++; plan(mc).blockEdge(ax, ay, az, tx, ty, tz); leg = null; stuckT = 0;
                if (++replans > 12) cancel();
            }
            default -> { }
        }
        if (ladder && ty > ay && p.onClimbable()) input.jump = true;   // under the trapdoor: hold on, do not slide down
        return true;
    }

    private static void steer(net.minecraft.client.player.LocalPlayer p, double x, double z) {
        float yaw = (float) Math.toDegrees(Math.atan2(-(x - p.getX()), z - p.getZ()));
        p.setYRot(p.getYRot() + net.minecraft.util.Mth.wrapDegrees(yaw - p.getYRot())); p.setYHeadRot(p.getYRot()); p.setXRot(0f);
        input.forward = true;
    }

    /** Closes what the walker opened, once the body is clear of it (also after the walk was called off). True while it is at it. */
    private static void closeAfter(Minecraft mc) {
        if (!gate.busy()) return;
        var run = GatherRun.current;
        // (the builder and the player in a pause steer themselves: a click would turn their view and change their slot)
        if (!FarmRun.driving() && (run == null || run.state != GatherRun.State.RUNNING && run.state != GatherRun.State.SURVEY)) { gate.forget(); return; }
        if (mc.player == null || mc.player.containerMenu != mc.player.inventoryMenu || mc.gameMode != null && mc.gameMode.isDestroying()) return;
        closeBehind(mc);
    }

    /** Whether the walk is in the middle of a door: it is not cut short there. */
    static boolean passingGate() { return active && gate.busy(); }

    private static boolean closeBehind(Minecraft mc) {
        gate.at(leg, idx);
        var p = mc.player;
        if (!gate.busy() || p == null || mc.level == null) return false;
        var what = gate.close(world(mc), p.getX(), p.getY(), p.getZ(), p.onGround(), p.isSecondaryUseActive());
        if (what == WalkGate.Do.CLICK) clickGate(mc, p);
        return what != null;
    }

    /** One right click on the block the gate asks for: only at a point of it that is in reach and the first thing the look ray meets. */
    private static void clickGate(Minecraft mc, net.minecraft.client.player.LocalPlayer p) {
        BlockPos q = new BlockPos(gate.cx, gate.cy, gate.cz);
        var eye = p.getEyePosition();
        for (var b : mc.level.getBlockState(q).getShape(mc.level, q).toAabbs()) for (double f : new double[] {0.5, 0.9, 0.1}) {
            var at = new net.minecraft.world.phys.Vec3(q.getX() + (b.minX + b.maxX) / 2, q.getY() + b.minY + f * (b.maxY - b.minY), q.getZ() + (b.minZ + b.maxZ) / 2);
            if (eye.distanceTo(at) > Chests.REACH) continue;
            var hit = mc.level.clip(new net.minecraft.world.level.ClipContext(eye, at, net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE, p));
            if (hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK || !hit.getBlockPos().equals(q)) continue;
            Chests.safeHand(mc);   // (should the door be gone on the server, nothing is put down in its place)
            Chests.use(mc, hit);
            if (plan != null) plan.invalidate();
            if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] clicked {} at {}: now {}", b, q, mc.level.getBlockState(q));
            return;
        }
        if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] {} at {} is not in view from {}", mc.level.getBlockState(q), q, p.position());
    }

    private static boolean onClimbable(Minecraft mc, net.minecraft.client.player.LocalPlayer p) { return p.onClimbable(); }

    private static boolean water(Minecraft mc, int x, int y, int z) {
        return mc.level.getFluidState(new BlockPos(x, y, z)).is(net.minecraft.tags.FluidTags.WATER);
    }

    private static boolean freeCell(Minecraft mc, int x, int y, int z) {
        var st = mc.level.getBlockState(new BlockPos(x, y, z));
        return st.getCollisionShape(mc.level, new BlockPos(x, y, z)).isEmpty() && !st.getFluidState().is(net.minecraft.tags.FluidTags.LAVA);
    }

    /** A surface cell to swim at: water in it, no water and nothing solid above. */
    private static boolean surfaceCell(Minecraft mc, int x, int y, int z) {
        return water(mc, x, y, z) && !water(mc, x, y + 1, z) && freeCell(mc, x, y + 1, z);
    }

    /** From below the surface: the nearest surface cell through the water body (any direction, so also the free cell diagonal to an overhang), else null. */
    private static int[] nearestSurface(Minecraft mc, int sx, int sy, int sz) {
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        q.add(new int[] {sx, sy, sz, 0}); seen.add(BlockPos.asLong(sx, sy, sz));
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};
        while (!q.isEmpty() && seen.size() < 3000) {
            int[] c = q.poll();
            if (surfaceCell(mc, c[0], c[1], c[2])) return c;
            if (c[3] > 24) continue;
            for (int[] d : dirs) {
                int nx = c[0] + d[0], ny = c[1] + d[1], nz = c[2] + d[2];
                if (!seen.add(BlockPos.asLong(nx, ny, nz))) continue;
                if (!water(mc, nx, ny, nz)) continue;   // swims through water cells only; the surface cell is itself water
                q.add(new int[] {nx, ny, nz, c[3] + 1});
            }
        }
        return null;
    }

    private static int ascents;
    /** Items the walker may put down as footing (not gravity blocks, nothing the build needs by itself: cobblestone, dirt, stone ...). */
    private static boolean footing(net.minecraft.world.item.ItemStack st) {
        if (st.isEmpty() || !(st.getItem() instanceof net.minecraft.world.item.BlockItem bi)) return false;
        var b = bi.getBlock();
        return b == Blocks.COBBLESTONE || b == Blocks.DIRT || b == Blocks.STONE || b == Blocks.COBBLED_DEEPSLATE || b == Blocks.NETHERRACK || b == Blocks.GRANITE
            || b == Blocks.DIORITE || b == Blocks.ANDESITE || b == Blocks.COARSE_DIRT || b == Blocks.DEEPSLATE;
    }

    private static int footingBlocks(net.minecraft.client.player.LocalPlayer p) {
        int n = 0;
        for (int i = 0; i < 36; i++) { var st = p.getInventory().getItem(i); if (footing(st)) n += st.getCount(); }
        return n;
    }

    /** The run has all it needs and goes home (GatherRun.scaffoldRule). */
    static boolean homeward;
    /** Ticks a block may take to count as quick to dig. */
    private static final int QUICK_DIG = 40;

    private static int spareFooting(net.minecraft.client.player.LocalPlayer p) {
        var have = new java.util.HashMap<String, Integer>();
        for (int i = 0; i < 36; i++) { var st = p.getInventory().getItem(i); if (footing(st)) have.merge(kind(st), st.getCount(), Integer::sum); }
        return mcb.gather.Footing.spare(have, footingFloors);
    }

    /** What the run needs of each kind (GatherRun.scaffoldRule, every round): blocks above it go into pillars and bridges first. */
    static java.util.Map<String, Integer> footingFloors = java.util.Map.of();
    private static final int SWAPPING = -2;

    /** The hotbar slot to take footing from ({@link mcb.gather.Footing}: what the run can spare first), -1 without any; {@link #SWAPPING}: it lay
     *  in the pack and was swapped in just now (as a player does with the inventory open and a number key), there from the next tick on. */
    private static int footingSlot(Minecraft mc, net.minecraft.client.player.LocalPlayer p) {
        var inv = p.getInventory();
        String[] kinds = new String[36];
        int[] counts = new int[36];
        for (int i = 0; i < 36; i++) { var st = inv.getItem(i); if (footing(st)) { kinds[i] = kind(st); counts[i] = st.getCount(); } }
        int s = mcb.gather.Footing.pick(kinds, counts, footingFloors, p.containerMenu == p.inventoryMenu);
        if (s < mcb.gather.Footing.HOTBAR) return s;
        mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, s, mcb.gather.Footing.swapInto(kinds, inv.getSelectedSlot()), net.minecraft.world.inventory.ContainerInput.SWAP, p);
        return SWAPPING;
    }

    static long cellsDug;
    private static int digT;
    private static BlockPos digging;

    private static boolean mineDone(Minecraft mc, int ax, int ay, int az, int tx, int ty, int tz) {
        for (BlockPos c : mineCells(ax, ay, az, tx, ty, tz)) if (!passableCell(mc, c.getX(), c.getY(), c.getZ())) return false;
        return true;
    }

    /** The block a dig step is to stand on is gone since the plan, or is sand or gravel hanging over nothing: the digging beside it lets it drop
     *  (seen: gravel over a cave fell three steps ahead, the walker went on by the old plan and fell 41). */
    private static boolean floorLost(Minecraft mc, int x, int y, int z) {
        if (passableCell(mc, x, y, z)) return true;
        return mc.level.getBlockState(new BlockPos(x, y, z)).getBlock() instanceof net.minecraft.world.level.block.FallingBlock
            && net.minecraft.world.level.block.FallingBlock.isFree(mc.level.getBlockState(new BlockPos(x, y - 1, z)));
    }

    private static boolean passableCell(Minecraft mc, int x, int y, int z) {
        BlockPos q = new BlockPos(x, y, z);
        var st = mc.level.getBlockState(q);
        return st.getCollisionShape(mc.level, q).isEmpty() && !st.is(Blocks.POWDER_SNOW);   // (powder snow has no shape until one falls into it: a dig step has to break it)
    }

    /** The powder snow cell last broken around the bot, and one that could not be. */
    private static int[] snowHole, snowNo;
    /** In powder snow: its head cell, then its feet cell broken (WalkPlan.snowAt), before anything is planned. True when it acted. */
    private static boolean snowStep(Minecraft mc, net.minecraft.client.player.LocalPlayer p, int px, int pz) {
        int[] c = plan(mc).snowAt(px, p.getY(), pz);
        if (c == null) { if (leg == null) stopDig(mc); return false; }   // (out: the attack let go, the window read again)
        if (java.util.Arrays.equals(c, snowNo)) return false;
        if (!mineStep(mc, p, c[0], c[1] + 1, c[2], c[0], c[1], c[2])) { snowNo = c; return false; }   // (may not be broken, or does not break: planned as it is)
        snowHole = c; leg = null; planT = 0;
        return true;
    }

    private static void stopDig(Minecraft mc) {
        if (plan != null && digging != null) plan.invalidate();
        if (digging != null) { mc.options.keyAttack.setDown(false); AimFree.digTarget = null; digging = null; }
    }

    /** The cells a MINE move from (ax,ay,az) to (tx,ty,tz) has to clear. */
    private static java.util.List<BlockPos> mineCells(int ax, int ay, int az, int tx, int ty, int tz) {
        java.util.List<BlockPos> l = new java.util.ArrayList<>();
        if (tx == ax && tz == az && ty < ay) { for (int y = ay - 1; y > ty - 1 + 0; y--) l.add(new BlockPos(ax, y, az)); return l; }   // a shaft down: the block under the feet
        l.add(new BlockPos(tx, ty, tz)); l.add(new BlockPos(tx, ty + 1, tz));
        if (ty > ay) l.add(new BlockPos(ax, ay + 2, az));                       // head room for the jump up
        return l;
    }

    /** The dig step of a MINE move: break what is in the way (from where the bot stands, as the dig step of gathering does), then walk / jump on. True when it acted. */
    private static boolean mineStep(Minecraft mc, net.minecraft.client.player.LocalPlayer p, int ax, int ay, int az, int tx, int ty, int tz) {
        for (BlockPos c : mineCells(ax, ay, az, tx, ty, tz)) {
            if (passableCell(mc, c.getX(), c.getY(), c.getZ())) continue;
            if (!GatherRules.mayBreak(c.getX(), c.getY(), c.getZ())) { if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] dig: may not break {}", c); stopDig(mc); return false; }   // the world changed under the plan: plan again
            net.minecraft.world.phys.Vec3 centre = net.minecraft.world.phys.Vec3.atCenterOf(c);
            if (p.getEyePosition().distanceTo(centre) > 4.3) { if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] dig: {} out of reach from {}", c, p.blockPosition()); stopDig(mc); return false; }
            if (digging == null || !digging.equals(c)) { digging = c.immutable(); digT = 0; }
            input.release();
            // cutting a step into a high bank: stay afloat while breaking. Not in shallow water with ground underfoot and the head out: off the
            // ground breaking takes five times as long, and the hopping lost the aim (seen: dirt not broken in 400 ticks)
            BlockPos under = p.blockPosition().below();
            if (p.isInWater() && (p.isUnderWater() || !mc.level.getBlockState(under).isFaceSturdy(mc.level, under, net.minecraft.core.Direction.UP))) input.jump = true;
            GatherRun.lookAt(p, centre);
            if (digT == 0) GatherRun.holdBestTool(mc, mc.level.getBlockState(c));
            AimFree.digTarget = digging;
            mc.options.keyAttack.setDown(true);
            if (++digT > 400) { if (VERBOSE) mcbc.McbcMod.LOG.info("[ownwalk] dig: {} not broken in 400 ticks ({})", c, mc.level.getBlockState(c)); stopDig(mc); return false; }
            return true;
        }
        stopDig(mc);
        return false;   // nothing left to break: the walk / jump goes on
    }

    static long bridgesPlaced;
    /** Blocks the walker has put down (pillars and bridges) since the game started. */
    static long placed() { return pillarsPlaced + bridgesPlaced; }
    /** Blocks put down per kind (item path) since the run started: what the way home costs (mcb.gather.WalkSlack). */
    private static final java.util.Map<String, Integer> placedKinds = new java.util.HashMap<>();
    static java.util.Map<String, Integer> placedKinds() { return new java.util.HashMap<>(placedKinds); }
    private static String kind(net.minecraft.world.item.ItemStack st) { return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).getPath(); }
    private static String heldKind(net.minecraft.client.player.LocalPlayer p) { return kind(p.getMainHandItem()); }
    /** The cells the walker put blocks into this run: never mined back by the gather (they are its way up and home). */
    private static final java.util.Set<BlockPos> placedCells = java.util.concurrent.ConcurrentHashMap.newKeySet();
    static java.util.Set<BlockPos> placedCells() { return placedCells; }
    static void resetPlaced() { placedCells.clear(); placedKinds.clear(); if (plan != null) { plan.newGoal(); plan.clearBlocked(); } }

    /** The bridge step: sneak to the edge towards the next cell, put a block into the cell under it against the side of the block underfoot
     *  (the builder's bridge: Moves.bridgeImpl), then walk on. True when it acted; false = no footing block or it cannot. */
    private static boolean bridgeStep(Minecraft mc, net.minecraft.client.player.LocalPlayer p, int ax, int ay, int az, int tx, int ty, int tz) {
        BlockPos floor = new BlockPos(tx, ty - 1, tz);
        if (!mc.level.getBlockState(floor).canBeReplaced()) return false;   // placed already: walk on
        int slot = footingSlot(mc, p);
        if (slot == SWAPPING) { input.release(); input.sneak = true; return true; }   // (sneaking: it may lean over the edge already)
        if (slot < 0) return false;
        int dx = Integer.signum(tx - ax), dz = Integer.signum(tz - az);
        input.release();
        input.sneak = true;
        // lean: the body towards the edge, about 0.3 past the middle of the own cell (sneaking holds it on the block)
        double along = (p.getX() - (ax + 0.5)) * dx + (p.getZ() - (az + 0.5)) * dz;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        if (along < 0.25) {
            p.setYRot(p.getYRot() + net.minecraft.util.Mth.wrapDegrees(yaw - p.getYRot())); p.setYHeadRot(p.getYRot()); p.setXRot(60f);
            input.forward = true;
            return true;
        }
        if (p.getInventory().getSelectedSlot() != slot) p.getInventory().setSelectedSlot(slot);
        if (GatherRun.opens(mc, new BlockPos(ax, ay - 1, az)) && !p.isSecondaryUseActive()) return true;   // (on a table: sneaking first, or the click opens it)
        var face = net.minecraft.core.Direction.getApproximateNearest(dx, 0, dz);
        var hitPoint = new net.minecraft.world.phys.Vec3(ax + 0.5 + 0.5 * dx, ay - 0.5, az + 0.5 + 0.5 * dz);
        GatherRun.lookAt(p, hitPoint);
        String kind = heldKind(p);   // (before the use: the last of a stack leaves the hand empty)
        var r = mc.gameMode.useItemOn(p, net.minecraft.world.InteractionHand.MAIN_HAND, new net.minecraft.world.phys.BlockHitResult(hitPoint, face, new BlockPos(ax, ay - 1, az), false));
        if (r.consumesAction()) { p.swing(net.minecraft.world.InteractionHand.MAIN_HAND); bridgesPlaced++; placedKinds.merge(kind, 1, Integer::sum); placedCells.add(floor.immutable()); if (plan != null) plan.invalidate(); }
        return true;
    }

    static long pillarsPlaced;
    private static boolean loggedPillar;
    private static int followT;
    private static int pillarFor = -1;
    private static float pitchWanted;

    /** The pillar step: look down, jump, put a block into the cell left under the feet once the feet are above it. True when it acted. */
    private static boolean pillarStep(Minecraft mc, net.minecraft.client.player.LocalPlayer p, int tx, int ty, int tz) {
        int slot = footingSlot(mc, p);
        if (slot == SWAPPING) { input.release(); return true; }
        if (slot < 0) return false;
        int cellY = ty - 1;   // the cell the block goes into: where the feet are now
        double hd = Math.hypot(tx + 0.5 - p.getX(), tz + 0.5 - p.getZ());
        input.release();
        p.setXRot(90f);
        // on a crafting table (gathering puts one under itself where there is no room beside it) or a chest: the click opens
        // it unless the player sneaks, and the pillar never got off the ground
        boolean opens = GatherRun.opens(mc, new BlockPos(tx, cellY - 1, tz));
        input.sneak = opens;
        if (hd > 0.2) {   // centre first, sneaking so as not to run off
            float yaw = (float) Math.toDegrees(Math.atan2(-(tx + 0.5 - p.getX()), tz + 0.5 - p.getZ()));
            p.setYRot(p.getYRot() + net.minecraft.util.Mth.wrapDegrees(yaw - p.getYRot())); p.setYHeadRot(p.getYRot());
            input.forward = true; input.sneak = true;
            return true;
        }
        if (p.getInventory().getSelectedSlot() != slot) p.getInventory().setSelectedSlot(slot);
        if (VERBOSE && !loggedPillar) { loggedPillar = true; mcbc.McbcMod.LOG.info("[ownwalk] pillar at {},{},{} slot {} feet {}", tx, cellY, tz, slot, p.getY()); }
        if (p.onGround() && p.getY() < cellY + 0.2) { input.jump = true; return true; }
        if (p.getY() >= cellY + 1.0 - 0.02 && mc.level.getBlockState(new BlockPos(tx, cellY, tz)).canBeReplaced() && (!opens || p.isSecondaryUseActive())) {
            var hit = new net.minecraft.world.phys.BlockHitResult(new net.minecraft.world.phys.Vec3(tx + 0.5, cellY, tz + 0.5), net.minecraft.core.Direction.UP, new BlockPos(tx, cellY - 1, tz), false);
            String kind = heldKind(p);   // (before the use: the last of a stack leaves the hand empty)
            var r = mc.gameMode.useItemOn(p, net.minecraft.world.InteractionHand.MAIN_HAND, hit);
            if (r.consumesAction()) { p.swing(net.minecraft.world.InteractionHand.MAIN_HAND); pillarsPlaced++; placedKinds.merge(kind, 1, Integer::sum); placedCells.add(new BlockPos(tx, cellY, tz)); if (plan != null) plan.invalidate(); }
        }
        return true;
    }

    /** Under the surface (eyes in water, feet cell not a surface cell): jump held and steer to the nearest surface cell. True when it acted. */
    private static boolean ascend(Minecraft mc, net.minecraft.client.player.LocalPlayer p) {
        int fx = p.blockPosition().getX(), fy = p.blockPosition().getY(), fz = p.blockPosition().getZ();
        if (!p.isUnderWater() && !(water(mc, fx, fy, fz) && water(mc, fx, fy + 1, fz))) return false;
        int[] t = nearestSurface(mc, fx, fy, fz);
        input.release();
        input.jump = true;
        if (t == null) { input.forward = false; return true; }
        double dx = t[0] + 0.5 - p.getX(), dz = t[2] + 0.5 - p.getZ(), hd = Math.sqrt(dx * dx + dz * dz);
        if (hd > 0.3) {
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            p.setYRot(p.getYRot() + net.minecraft.util.Mth.wrapDegrees(yaw - p.getYRot()));
            p.setYHeadRot(p.getYRot());
            p.setXRot(t[1] > fy ? -30f : 0f);
            input.forward = true;
        }
        ascents++;
        return true;
    }

    /** The y of the surface cell of column (x,z) as the world shows it now (the feet cell above the highest solid block), or fallback. */
    private static int columnY(Minecraft mc, int x, int z, int fallback) {
        var level = mc.level;
        if (!mcbc.LocalClient.loaded(level, x, z) || level.dimension() == net.minecraft.world.level.Level.NETHER) return fallback;   // (there the top of a column is the bedrock roof)
        int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        return y;
    }
}
