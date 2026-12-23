package mcbc.gather;

import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import mcb.bot.MinePlan;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * (own mining) Mines the wanted kind of block: {@link MinePlan} picks the nearest block that
 * can be reached and a cell to stand in beside it, {@link OwnWalk} walks there, then the dig step's aim-free break
 * ({@link AimFree#digTarget}, the attack held, the best tool in hand) breaks it. Off by default (one build took over 770 s in 4 of 8 runs); -Dmcbc.ownMine=tunnel (MCBC_OWN_MINE=tunnel) turns it on;
 * Baritone mines otherwise. Game thread: {@link #tick} once per client tick (GatherWalk.tick).
 *
 * <p>The base's own blocks (the {@code never} set, {@link BaseGuard#wouldRefuse}) and blocks given up on are not candidates; a block with
 * liquid next to it is not either (MinePlan). A tool that breaks mid-step is GatherAction's business (it ends the step when none is
 * carried). Walks over drops are not planned: the stance is beside the block, so the drop lands within pick-up reach.
 * When no block is found three times in a row the miner stops being active, which is how Baritone's "found nothing" looks to the step
 * (it then looks for trees/places elsewhere and starts the miner again).
 */
final class OwnMine {
    private OwnMine() { }

    private static final String MODE = OwnModes.MINE;
    /** Default off (Baritone mines). -Dmcbc.ownMine=tunnel: exposed blocks and, for stone and ore, stairs/shafts to buried ones; Baritone walks and takes the steps handed over. -Dmcbc.ownMine=on: exposed blocks only; =off: Baritone mines. */
    static final boolean FLAG = MODE.equals("on") || MODE.equals("tunnel");
    static final boolean TUNNEL = MODE.equals("tunnel");
    /** (off: measured, dirt took 119 s and 32 s with it, 5 s without) walking onto drops left lying; standing on the block and dropping onto it. */
    static final boolean SHAFT = !"off".equalsIgnoreCase(System.getProperty("mcbc.ownMine.shaft", "on"));
    /** How deep a shaft may go below the feet (default 3: deeper ones leave the next round a climb Baritone is slow at; -Dmcbc.ownMine.shaftMax=N). */
    static final int SHAFT_MAX = Integer.getInteger("mcbc.ownMine.shaftMax", 3);
    static final boolean PICKUP_WALK = Boolean.getBoolean("mcbc.ownMine.pickup"), STAND_ON = Boolean.getBoolean("mcbc.ownMine.standOn");

    private enum S { FIND, WALK, BREAK, WAIT, PICKUP, TUNNEL, RETURN, MOVE }

    private static boolean active;
    /** The hybrid has given this step to Baritone (no exposed block in reach). */
    static boolean handed;
    /** What it remembers of the run, the kind, the step and the staircase (in core, with tests). */
    private static final mcb.bot.MineStep ms = new mcb.bot.MineStep();
    private static List<Block> blockList = List.of();
    private static mcb.gather.GatherRules rules;
    static long handovers;
    private static BitSet wanted = new BitSet();
    private static Set<BlockPos> never = Set.of();
    private static final Set<BlockPos> bad = new HashSet<>();
    private static S s = S.FIND;
    private static int t, noneT, walkT, tries, answerT;
    private static BlockPos block, stance;
    private static BlockPos lastBlock;
    /** The buried block the staircase goes to. */
    private static BlockPos tB;
    private static float tHealth;
    /** For the notes: blocks picked / broken / given up on / searches with nothing. */
    static long picked, broken, gaveUp, nothing;

    static boolean active() { return active; }

    /** The run's build: the may-break rule (GatherRules) is asked of the game's blocks, the guard and the build's box. */
    private static mcb.schem.Schem ctxSchem;
    private static BlockPos ctxOrigin;

    static void context(mcb.schem.Schem schem, BlockPos origin) {
        ctxSchem = schem; ctxOrigin = origin;
        // (a second run in the same client starts from nothing: not from the last one's handed step, anchor or given-up blocks)
        ms.newRun(); bad.clear(); wanted = new BitSet();
        java.util.Set<String> kinds = new HashSet<>();
        if (mcb.build.StateInfo.N == 0) mcb.build.StateInfo.init();
        mcb.build.Target target = new mcb.build.Target(schem);
        for (int i = 0; i < target.ids.length; i++) if (target.ids[i] != 0) kinds.add(mcb.build.StateInfo.blockName[target.ids[i]]);
        rules = new mcb.gather.GatherRules(new mcb.gather.GatherRules.World() {
            public String block(int x, int y, int z) {
                var mc = Minecraft.getInstance();
                return mc.level == null ? "air" : net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(new BlockPos(x, y, z)).getBlock()).getPath();
            }
            public boolean guarded(int x, int y, int z) { return BaseGuard.wouldRefuse(new BlockPos(x, y, z)); }
            public boolean inBuild(int x, int y, int z) { return mcbc.GatherBridge.inBox(schem, origin, new BlockPos(x, y, z), 0); }
        }, kinds);
    }

    /** No deeper than this for the kind: redstone and diamond stay above the lava lakes, as for Baritone. */
    private static int floor = Integer.MIN_VALUE;

    static boolean start(List<Block> blocks, Set<BlockPos> leaveAlone) {
        BitSet w = new BitSet();
        blockList = List.copyOf(blocks);
        logStep = false; stoneStep = false;
        for (Block b : blocks) {
            String n = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath();
            if (n.endsWith("_log")) logStep = true;
            if (n.equals("stone") || n.equals("deepslate") || n.endsWith("_ore") || n.equals("andesite") || n.equals("granite") || n.equals("diorite") || n.equals("tuff")) stoneStep = true;
        }
        floor = GatherBaritone.lowest(blocks);
        handed = false;
        for (Block b : blocks) for (BlockState st : b.getStateDefinition().getPossibleStates()) w.set(Block.getId(st));
        if (!w.equals(wanted)) { bad.clear(); ms.newKind(); }
        wanted = w;
        // a step already given to Baritone stays with it (each retry of the step restarted the miner, which tried again and handed over again:
        // 146-303 s in the dirt round)
        if (ms.handed) {
            never = leaveAlone == null ? Set.of() : leaveAlone;
            blockList = List.copyOf(blocks);
            active = false; handed = true;
            return GatherBaritone.mine(blockList, never);
        }
        never = leaveAlone == null ? Set.of() : leaveAlone;
        active = true; s = S.FIND; t = 0; noneT = 0; tries = 0; block = null; stance = null; walkFails = 0;
        var mcp = Minecraft.getInstance().player;
        ms.begin(mcp == null ? Integer.MAX_VALUE : mcp.blockPosition().getY());
        // a new step that starts at the bottom of our own stairs: back up them first (they are a planned way back), then look from the top
        // (seen: the dirt round after 56 cobblestone went to Baritone from 15 below and took 115-180 s against 46)
        if (mcp != null && ms.belowStairs(mcp.blockPosition().getX(), mcp.blockPosition().getY(), mcp.blockPosition().getZ())) {
            BlockPos anchor = new BlockPos(ms.anchor[0], ms.anchor[1], ms.anchor[2]);
            s = S.RETURN; OwnWalk.walkTo(anchor); returnT = 0;
            mcbc.McbcMod.event("ownmine: back up the stairs to " + anchor.toShortString() + " from " + mcp.blockPosition().toShortString());
        }
        return true;
    }

    static void cancel() {
        handed = false;
        if (!active) return;
        active = false; ms.walking = false;
        AimFree.digTarget = null;
        Minecraft mc = Minecraft.getInstance();
        if (mc.options != null) { mc.options.keyAttack.setDown(false); mc.options.keyUp.setDown(false); }
        OwnWalk.cancel();
    }

    private static void giveUp(String why) {
        Minecraft.getInstance().options.keyUp.setDown(false);
        if (block != null) { bad.add(block); gaveUp++; mcbc.McbcMod.event("ownmine: gave up on " + block.toShortString() + " (" + why + ")"); }
        AimFree.digTarget = null;
        Minecraft.getInstance().options.keyAttack.setDown(false);
        OwnWalk.cancel();
        s = S.FIND; t = 0; tries = 0;
    }

    static void tick(Minecraft mc) {
        if (!FLAG || !active) return;
        var p = mc.player;
        if (p == null || mc.level == null) { cancel(); return; }
        t++;
        if (++beat % 200 == 0) mcbc.McbcMod.event("ownmine: state " + s + " t=" + t + " block=" + (block == null ? "-" : block.toShortString()) + " tB=" + (tB == null ? "-" : tB.toShortString()) + " bad=" + bad.size() + " noneT=" + noneT + " tFails=" + ms.fails + " at " + p.blockPosition().toShortString() + (OwnWalk.walking() ? " walking" : ""));
        switch (s) {
            case FIND -> {
                if (t % 10 != 1) return;
                BlockPos me = p.blockPosition();
                OwnWalk.minePlan(mc).minFeetY = STAND_ON && ms.startY != Integer.MAX_VALUE ? ms.startY - 1 : Integer.MAX_VALUE;
                // stone: as deep as its stairs may go, for digging and for the walls of its own hole; other exposed blocks (and the other kinds) at most 3 below
                // the start: it does not walk down a hill for one
                OwnWalk.minePlan(mc).minY = Math.max(floor, ms.lowest(stoneStep));
                OwnWalk.minePlan(mc).reachUp = logStep ? 4 : 0;   // (a trunk over the pit it stands in: the logs 3 and 4 above the feet were in reach)
                OwnWalk.minePlan(mc).farMinY = Math.max(floor, ms.lowestFar());
                OwnWalk.minePlan(mc).ownHole = ms.dugDown();
                MinePlan.Target tg = OwnWalk.minePlan(mc).find(me.getX(), me.getY(), me.getZ(), id -> wanted.get(id),
                    OwnMine::leave);
                if (tg == null && (!TUNNEL || !stoneStep)) {
                    // hybrid: nothing exposed to reach without digging: Baritone mines (it digs), and walks home
                    if (++noneT >= 2) {
                        active = false; handed = true; ms.toBaritone(); handovers++;
                        mcbc.McbcMod.event("ownmine: handed to Baritone (" + OwnWalk.minePlan(mc).lastWhy.replaceAll(" first .*", "") + ")");
                        GatherBaritone.mine(blockList, never);
                    }
                    return;
                }
                if (tg == null) {
                    int[] bur = OwnWalk.minePlan(mc).findBuried(me.getX(), me.getY(), me.getZ(), id -> wanted.get(id),
                        OwnMine::leave);
                    // a shaft first, where one is allowed (Baritone's walk home climbs out): the shallowest stone in the columns beside the feet
                    OwnWalk.minePlan(mc).shaftMax = OwnWalk.ON || !SHAFT ? 0 : SHAFT_MAX;
                    int[] sh = OwnWalk.minePlan(mc).findShaft(me.getX(), me.getY(), me.getZ(), id -> wanted.get(id),
                        OwnMine::leave);
                    if (sh != null && p.onGround() && sh[1] >= Math.max(floor, ms.lowest(true))) {
                        if (startTunnel(mc, p, sh)) { s = S.TUNNEL; t = 0; noneT = 0; return; }
                        bad.add(new BlockPos(sh[0], sh[1], sh[2]));   // (no shaft holds: the stairs' block below)
                    }
                    // not deeper than 8 below where the step started (shafts of 5 from wherever it stood chained down 27 blocks,
                    // and the next round, dirt, then climbed out for 260 s)
                    if (bur != null && bur[1] < Math.max(floor, ms.lowest(true))) bur = null;
                    if (bur != null && me.getY() - bur[1] <= 14 && p.onGround()) {
                        if (startTunnel(mc, p, bur)) { s = S.TUNNEL; t = 0; noneT = 0; return; }
                        bad.add(new BlockPos(bur[0], bur[1], bur[2]));   // (no staircase holds to it: the next nearest next time)
                        if (++ms.fails >= 3 && !moveToStart(mc, p)) handOver("no staircase holds to the nearest buried blocks");
                        return;
                    }
                    nothing++;
                    if (++noneT >= 3) { if (TUNNEL) { if (!moveToStart(mc, p)) handOver("no buried block in range either"); } else { active = false; mcbc.McbcMod.event("ownmine: no block of the kind in reach (" + nothing + " searches)"); } }
                    return;
                }
                noneT = 0; picked++;
                block = new BlockPos(tg.bx, tg.by, tg.bz); stance = new BlockPos(tg.sx, tg.sy, tg.sz);
                if (block.equals(lastBlock)) tries++; else tries = 0;
                lastBlock = block;
                if (tries > 3) { giveUp("picked again and again"); return; }
                if (tg.leg.length <= 1 || close(mc)) { s = S.BREAK; t = 0; }
                else { OwnWalk.walkTo(stance); s = S.WALK; t = 0; walkT = 0; walkGainT = 0; walkBest = Double.MAX_VALUE; }
            }
            case WALK -> {
                if (!gone(mc) && close(mc) && p.onGround() && (!OwnWalk.walking() || t > 5)) { OwnWalk.cancel(); s = S.BREAK; t = 0; return; }
                if (gone(mc)) { OwnWalk.cancel(); s = S.FIND; t = 0; return; }
                if (!OwnWalk.walking()) {   // arrived, or the walk gave up
                    if (reach(mc)) { s = S.BREAK; t = 0; } else giveUp("not in reach at the stance");
                    return;
                }
                // stalled: no gain on the way to the stance for 4 s (seen: four walks of 45 s each in a dug area, the bot going up and down)
                double dd = p.position().distanceToSqr(Vec3.atCenterOf(stance));
                if (dd < walkBest - 0.25) { walkBest = dd; walkGainT = walkT; }
                if (++walkT > 20 * 45 || walkT - walkGainT > 80) {
                    giveUp("walk " + (walkT > 20 * 45 ? "took too long" : "stalled"));
                    if (++walkFails >= 2) handOver("two walks to a stance failed in a row");
                }
            }
            case BREAK -> {
                if (gone(mc)) {
                    broken++; lastBroken = block; walkFails = 0;
                    // chain: the next block of the kind already in reach from here (a stance where the bot stands) is broken at once, without the
                    // drop wait and a new find tick (2.1 s a stone against Baritone's 1.7); the drops come in while it breaks
                    if (!logStep) {
                        BlockPos me = p.blockPosition();
                        OwnWalk.minePlan(mc).maxRoutes = 1;   // (only one in reach from here counts)
                        MinePlan.Target nx;
                        try { nx = OwnWalk.minePlan(mc).find(me.getX(), me.getY(), me.getZ(), id -> wanted.get(id), OwnMine::leave); } finally { OwnWalk.minePlan(mc).maxRoutes = 3; }
                        if (nx != null && nx.leg.length <= 1) {
                            block = new BlockPos(nx.bx, nx.by, nx.bz); stance = new BlockPos(nx.sx, nx.sy, nx.sz);
                            if (close(mc) || reach(mc)) { chained++; t = 0; return; }
                        }
                    }
                    AimFree.digTarget = null; mc.options.keyAttack.setDown(false); mc.options.keyUp.setDown(false);
                    s = S.WAIT; t = 0; answerT = 0; return;
                }
                if (!reach(mc)) { AimFree.digTarget = null; mc.options.keyAttack.setDown(false); mc.options.keyUp.setDown(false); s = S.FIND; t = 0; return; }
                if (t == 1) {
                    var inv = p.getInventory();
                    int sel = inv.getSelectedSlot();
                    var held = inv.getSelectedItem().getItem();
                    GatherRun.holdBestTool(mc, mc.level.getBlockState(block));
                    attackFrom = inv.getSelectedSlot() == sel && inv.getSelectedItem().getItem() == held ? 1 : 3;   // (no swap: no wait for it)
                }
                AimFree.digTarget = block;
                GatherRun.lookAt(p, Vec3.atCenterOf(block));
                mc.options.keyAttack.setDown(t >= attackFrom);   // (after a hotbar swap: the swap first)
                // up against it (Baritone's way): from the far side of the stance cell the drop lands out of pick-up reach (1.3); only for a block
                // at the feet or higher (one under the feet: that is a hole to fall into)
                double hx = p.getX() - (block.getX() + 0.5), hz = p.getZ() - (block.getZ() + 0.5);
                boolean nudge = block.getY() >= p.blockPosition().getY() && hx * hx + hz * hz > 1.1 * 1.1 && t < 30 && p.onGround();
                mc.options.keyUp.setDown(nudge);
                if (t > 20 * 8) giveUp("break took too long");
            }
            case TUNNEL -> tunnel(mc, p);
            case RETURN -> {
                if (++returnT > 20 * 30 || (returnT > 10 && !OwnWalk.walking())) {
                    OwnWalk.cancel();
                    ms.backUp(p.blockPosition().getY());   // (once: up, or not walkable: Baritone's digging is not our stairs)
                    s = S.FIND; t = 0;
                }
            }
            case MOVE -> {
                // the cell itself, not the one beside it: from there no staircase may hold
                boolean there = p.onGround() && moveTo.at(p.blockPosition().getX(), p.blockPosition().getY(), p.blockPosition().getZ());
                if (!there && t <= 20 * 20 && (t <= 10 || OwnWalk.walking())) return;
                OwnWalk.cancel();
                ms.moved = true;
                if (!there) { handOver("did not get to the place for the stairs, at " + p.blockPosition().toShortString()); return; }
                ms.movedTo(p.blockPosition().getY());
                t = 0; noneT = 0;
                s = startTunnel(mc, p, new int[] {moveTo.bx, moveTo.by, moveTo.bz}) ? S.TUNNEL : S.FIND;
            }
            case WAIT -> {
                // (with mcbc.clientRate the drop shows only some ticks after the client's own break: counted from the server's answer)
                if (mcb.gather.AnswerWait.dropPending(++answerT, mcbc.Answers.settled(mc), mcbc.Answers.LATE)) { t = 0; return; }
                if (t <= 2) return;
                // a drop still lying near the broken block (it fell into a hole or onto a ledge): walk onto it
                drop = (PICKUP_WALK || logStep) && lastBroken != null && !lastBroken.equals(pickedFor) ? dropNear(mc, lastBroken) : null;
                if (drop != null) { pickedFor = lastBroken; OwnWalk.walkTo(drop); s = S.PICKUP; t = 0; pickups++; return; }
                s = S.FIND; t = 0;
            }
            case PICKUP -> {
                if ((t > 10 && !OwnWalk.walking()) || t > 60 || dropNear(mc, lastBroken) == null) { OwnWalk.cancel(); s = S.FIND; t = 0; }
            }
        }
    }

    private static MinePlan.Start moveTo;
    /** Once per kind: no staircase holds from here (in a tree, or between water and the build), so go to the nearest ground from which one does; false if there is none. */
    private static boolean moveToStart(Minecraft mc, net.minecraft.client.player.LocalPlayer p) {
        if (ms.moved || !stoneStep) return false;
        BlockPos me = p.blockPosition();
        OwnWalk.minePlan(mc).shaftMax = OwnWalk.ON || !SHAFT ? 0 : SHAFT_MAX;
        long t0 = System.nanoTime();
        MinePlan.Start st = OwnWalk.minePlan(mc).tunnelStart(me.getX(), me.getY(), me.getZ(), id -> wanted.get(id),
            id -> { String n = mcb.build.StateInfo.blockName[id]; return mcb.gather.GatherRules.natural(n) && !n.endsWith("_leaves") && !n.endsWith("_log"); },
            id -> mcb.gather.GatherRules.natural(mcb.build.StateInfo.blockName[id]),
            OwnMine::leave, 8, 8, Math.max(floor, ms.lowestAfterMove()));
        String took = " (" + (System.nanoTime() - t0) / 1_000_000 + " ms)";
        if (st == null) { ms.moved = true; mcbc.McbcMod.event("ownmine: no place near for a staircase either" + took); return false; }
        moveTo = st;
        mcbc.McbcMod.event("ownmine: no staircase from " + me.toShortString() + ", one of " + st.steps + " steps from " + st.x + ", " + st.y + ", " + st.z + (st.leg == null ? ", no plain walk" : ", walk " + (st.leg.length - 1)) + took);
        OwnWalk.walkTo(new BlockPos(st.x, st.y, st.z));
        s = S.MOVE; t = 0;
        return true;
    }

    /** Not dug on the way to a block: the base's own, what the rules refuse, round the build, our stairs. */
    private static boolean leaveDig(int x, int y, int z) {
        BlockPos q = new BlockPos(x, y, z);
        return never.contains(q) || ms.isFloor(x, y, z) || BaseGuard.wouldRefuse(q) || (rules != null && !rules.mayBreak(x, y, z)) || nearBuild(x, y, z);
    }
    /** Not taken as a block of the step either: those, and the ones given up on. */
    private static boolean leave(int x, int y, int z) { return bad.contains(new BlockPos(x, y, z)) || leaveDig(x, y, z); }

    /** Near the build box (2 round it, from 3 below to its top): not dug, the build stands on it (seen: a hole beside the box, 'no way to place'). */
    private static boolean nearBuild(int x, int y, int z) {
        return ctxSchem != null && mcbc.GatherBridge.inBox(ctxSchem, ctxOrigin, new BlockPos(x, y, z), 2);
    }

    /** A cell nothing solid or liquid is in: walkable. */
    private static boolean clear(Minecraft mc, BlockPos c) {
        BlockState st = mc.level.getBlockState(c);
        return st.getCollisionShape(mc.level, c).isEmpty() && st.getFluidState().isEmpty();
    }

    /** Liquid in the cell or beside it (breaking would let it in). */
    private static boolean wet(Minecraft mc, BlockPos c) {
        if (!mc.level.getFluidState(c).isEmpty()) return true;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) if (!mc.level.getFluidState(c.relative(d)).isEmpty()) return true;
        return false;
    }

    /** The planned staircase (MinePlan.tunnelPath), the step being made, how far through its cells, whether walking into it. */
    private static int beat;
    private static BlockPos lastBroken, drop;
    static long pickups, chained;
    /** A log step: a lost log costs a 3-4 s bare-hand break, a walk onto it less (for dirt and stone the walk lost time). */
    private static boolean logStep;
    /** A stone or ore step: the only kind worth a tunnel (dirt, sand, logs are on the surface; seen: an 18-cell staircase down to buried dirt 13 below home). */
    private static boolean stoneStep;
    private static int returnT;
    private static int attackFrom = 3, walkGainT, walkFails;
    private static double walkBest = Double.MAX_VALUE;
    static java.util.Set<net.minecraft.world.item.Item> wantedItems = java.util.Set.of();
    private static BlockPos pickedFor;

    /** An item lying within 2.5 blocks of the broken block and more than a block from the player (not picked up by itself), or null. */
    private static BlockPos dropNear(Minecraft mc, BlockPos b) {
        if (b == null) return null;
        var box = new net.minecraft.world.phys.AABB(b).inflate(2.5);
        for (var e : mc.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, box)) {
            if (e.distanceTo(mc.player) <= 1.2) continue;
            if (!wantedItems.isEmpty() && !wantedItems.contains(e.getItem().getItem())) continue;   // (seeds, saplings, flowers: not worth a walk)
            if (Math.abs(e.getY() - mc.player.getY()) > 3) continue;
            return e.blockPosition();
        }
        return null;
    }

    /** Plans a whole staircase to a stance beside the buried block B (a place it can always walk back up); false if none holds. */
    private static boolean startTunnel(Minecraft mc, net.minecraft.client.player.LocalPlayer p, int[] bur) {
        BlockPos me = p.blockPosition();
        OwnWalk.minePlan(mc).shaftMax = OwnWalk.ON || !SHAFT ? 0 : SHAFT_MAX;   // (a shaft only while Baritone walks home: it climbs out)
        MinePlan.Tunnel t = OwnWalk.minePlan(mc).tunnelPath(me.getX(), me.getY(), me.getZ(), bur[0], bur[1], bur[2],
            id -> mcb.gather.GatherRules.natural(mcb.build.StateInfo.blockName[id]),
            OwnMine::leaveDig);
        if (t == null) return false;
        if (t.steps > 8) return false;   // (a long tunnel sideways loses to Baritone: 14 steps, 30 cells, 60 s; it takes the step)
        tB = new BlockPos(bur[0], bur[1], bur[2]);
        ms.stairs(t, me.getX(), me.getY(), me.getZ());
        tHealth = p.getHealth();
        mcbc.McbcMod.event("ownmine: staircase of " + t.steps + " steps (" + t.digCount + " cells) from " + me.toShortString() + " to " + tB.toShortString());
        return true;
    }

    /** Holds something that is not a tool when no tool is quicker on this block: a pickaxe on dirt is no faster than a hand and loses a use per block. */
    private static void holdForBlock(Minecraft mc, BlockState st) {
        var inv = mc.player.getInventory();
        float best = 1.0f;
        for (int i = 0; i < 36; i++) best = Math.max(best, inv.getItem(i).getDestroySpeed(st));
        if (best > 1.0f) { GatherRun.holdBestTool(mc, st); return; }
        for (int i = 0; i < 9; i++) {
            var it = inv.getItem(i);
            if (it.isEmpty() || !it.isDamageableItem()) { inv.setSelectedSlot(i); return; }
        }
    }

    /**
     * Digs the planned staircase: the cells of a step are broken (the aim-free break, a tool only where it is quicker), then the player walks
     * into the step; at the last one it takes the block. Gives up on liquid, a health drop of 3, a cell that takes 25 s, a step it cannot get
     * into; two give-ups in a row and the step goes to Baritone (the hybrid).
     */
    private static void tunnel(Minecraft mc, net.minecraft.client.player.LocalPlayer p) {
        if (p.getHealth() < tHealth - 3) { giveUpTunnel("health drop"); return; }
        if (!wanted.get(Block.getId(mc.level.getBlockState(tB)))) { endTunnel(mc); s = S.FIND; t = 0; return; }   // (taken by something else)
        int stepEnd = ms.path.stepEnd[ms.step], from = ms.step == 0 ? 0 : ms.path.stepEnd[ms.step - 1];
        if (ms.step >= ms.path.steps) {   // at the stance beside the block
            endTunnel(mc);
            if (AimFree.hitOn(mc, tB, p.getEyePosition()) == null) { giveUpTunnel("stance not in reach of the block"); return; }
            block = tB; s = S.BREAK; t = 0; ms.fails = 0;
            return;
        }
        if (ms.dug < stepEnd - from + 0 && from + ms.dug < stepEnd) {   // cells of this step still to break
            int k = from + ms.dug;
            BlockPos c = new BlockPos(ms.path.dig[3 * k], ms.path.dig[3 * k + 1], ms.path.dig[3 * k + 2]);
            if (clear(mc, c)) { ms.dug++; ms.ticks = 0; AimFree.digTarget = null; mc.options.keyAttack.setDown(false); return; }
            if (wet(mc, c)) { giveUpTunnel("liquid beside " + c.toShortString()); return; }
            if (AimFree.hitOn(mc, c, p.getEyePosition()) == null) { giveUpTunnel("cell out of reach"); return; }
            ms.ticks++;
            if (ms.ticks == 1) holdForBlock(mc, mc.level.getBlockState(c));
            AimFree.digTarget = c;
            GatherRun.lookAt(p, Vec3.atCenterOf(c));
            mc.options.keyAttack.setDown(ms.ticks > 2);
            if (ms.ticks > 20 * 8) giveUpTunnel("a cell took too long to break");
            return;
        }
        AimFree.digTarget = null; mc.options.keyAttack.setDown(false);
        BlockPos f = new BlockPos(ms.path.feet[3 * (ms.step + 1)], ms.path.feet[3 * (ms.step + 1) + 1], ms.path.feet[3 * (ms.step + 1) + 2]);
        if (!ms.walking) { OwnWalk.walkTo(f); ms.walking = true; ms.ticks = 0; return; }
        if (OwnWalk.walking() && ++ms.ticks < 20 * 20) return;
        OwnWalk.cancel(); ms.walking = false;
        if (p.blockPosition().distSqr(f) > 2) { giveUpTunnel("did not get into the step at " + f.toShortString()); return; }
        ms.stepDone();
    }

    /** The step goes to Baritone (it digs, and walks home): nothing here can reach what is wanted without a way back. */
    private static void handOver(String why) {
        active = false; handed = true; ms.toBaritone(); handovers++; ms.fails = 0;
        mcbc.McbcMod.event("ownmine: handed to Baritone (" + why + ")");
        GatherBaritone.mine(blockList, never);
    }

    private static void endTunnel(Minecraft mc) {
        AimFree.digTarget = null; mc.options.keyAttack.setDown(false);
        OwnWalk.cancel(); ms.walking = false;
    }

    private static void giveUpTunnel(String why) {
        if (tB != null) { bad.add(tB); gaveUp++; mcbc.McbcMod.event("ownmine: staircase to " + tB.toShortString() + " given up (" + why + ")"); }
        endTunnel(Minecraft.getInstance());
        tB = null; ms.path = null;
        if (++ms.fails >= 2) { handOver(ms.fails + " staircases given up"); return; }
        s = S.FIND; t = 0;
    }

    /** The block is no longer one of the wanted kind (broken, by us or by anything). */
    private static boolean gone(Minecraft mc) {
        return block == null || !wanted.get(Block.getId(mc.level.getBlockState(block)));
    }

    /** Beside the block (within about a block and a half sideways) and in reach: the drop lands within pick-up reach, which a break from 4 blocks away does not. */
    private static boolean close(Minecraft mc) {
        if (!reach(mc)) return false;
        // (a block under the feet only from the planned stance: from up here its drop falls out of reach, seen: a log two below the
        // leaves the bot stood on)
        if (block.getY() < mc.player.blockPosition().getY()) return false;
        double dx = mc.player.getX() - (block.getX() + 0.5), dz = mc.player.getZ() - (block.getZ() + 0.5);
        return dx * dx + dz * dz <= 1.9 * 1.9;
    }

    /** The block is within the break reach of the eye. */
    private static boolean reach(Minecraft mc) {
        return block != null && AimFree.hitOn(mc, block, mc.player.getEyePosition()) != null;
    }
}
