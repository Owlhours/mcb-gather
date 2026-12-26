package mcbc.gather;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.pathing.goals.GoalGetToBlock;
import baritone.api.pathing.goals.GoalNear;
import baritone.api.pathing.goals.GoalRunAway;
import baritone.api.pathing.goals.GoalXZ;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;

/**
 * The Baritone calls gathering makes: mine blocks, walk somewhere, stop. Baritone is optional, so this class is only
 * touched once {@code mcbc.Baritones.present()} said yes.
 */
final class GatherBaritone {
    private GatherBaritone() { }

    private static IBaritone b() {
        return BaritoneAPI.getProvider().getPrimaryBaritone();
    }

    /** The last thing Baritone was told to do (so it can be told again with new settings), or null. */
    private static Runnable last;

    private static void run(Runnable r) {
        last = r;
        r.run();
    }

    /** Mine any of these blocks until told to stop (the run counts the items itself). */
    static void mine(List<Block> blocks) {
        mine(blocks, java.util.Set.of());
    }

    /**
     * Mine any of these blocks, never the ones at {@code never} (the base's own): they go on the mine process's
     * blacklist, the list it keeps of places it gave up on. Baritone has no setting for that, so the list is reached
     * by reflection (its second {@code List<BlockPos>} field); false if that failed (the run then relies on the base
     * guard and on moving further out).
     */
    static boolean mine(List<Block> blocks, java.util.Set<BlockPos> never) {
        Block[] bs = blocks.toArray(new Block[0]);
        boolean[] ok = {true};
        // with no known block of the kind, Baritone explores at legitMineYLevel (diamond level): for anything but ores
        // that takes the run deep under the surface it needs (sand, logs, dirt), so it explores at its own height
        // (coal, iron and copper keep that height, as in 0.9.10; a rarer ore has its own, oreLevel)
        boolean ore = blocks.stream().anyMatch(k -> net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(k).getPath().endsWith("_ore"));
        var pl = net.minecraft.client.Minecraft.getInstance().player;
        if (ore) oreLevel(blocks, pl == null ? 64 : pl.getBlockY());
        else {
            levelBeforeRare = null;
            BaritoneAPI.getSettings().minYLevelWhileMining.value = userMinY;
            if (pl != null) BaritoneAPI.getSettings().legitMineYLevel.value = pl.getBlockY();
        }
        run(() -> {
            BaritoneAPI.getSettings().allowDownward.value = !careful;
            b().getMineProcess().mine(0, bs);
            if (!never.isEmpty()) ok[0] = blacklist(b().getMineProcess(), never);
        });
        return ok[0];
    }

    /** Where each rarer ore is densest (block path without "deepslate_"); redstone and diamond stay above the lava. */
    private static final java.util.Map<String, Integer> RARE_LEVEL = java.util.Map.of("redstone_ore", -52, "diamond_ore", -52,
        "gold_ore", -16, "lapis_ore", 0);
    /** Caves below y -54 are lava lakes: redstone and diamond targets below this are left (offset from the world's bottom). */
    private static final int ABOVE_LAVA = 12;
    private static int userMinY;
    /** The explore level the common ores go on using, saved while a rarer ore's level is set; null otherwise. */
    private static Integer levelBeforeRare;

    /**
     * Sets the height Baritone tunnels at when it knows no block of a rarer ore (emerald: its own height, mountains) and
     * how deep it may go for a target. Coal, iron and copper keep what they had before.
     */
    private static void oreLevel(List<Block> blocks, int playerY) {
        Settings s = BaritoneAPI.getSettings();
        String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(blocks.get(0)).getPath().replace("deepslate_", "");
        Integer level = id.equals("emerald_ore") ? Integer.valueOf(playerY) : RARE_LEVEL.get(id);
        s.minYLevelWhileMining.value = level != null && level == -52 ? ABOVE_LAVA : userMinY;
        if (level != null) {
            if (levelBeforeRare == null) levelBeforeRare = s.legitMineYLevel.value;
            s.legitMineYLevel.value = level;
        } else if (levelBeforeRare != null) {
            s.legitMineYLevel.value = levelBeforeRare;
            levelBeforeRare = null;
        }
    }

    /** The lowest feet height for mining these blocks (the own miner's; Baritone has it as minYLevelWhileMining). */
    static int lowest(List<Block> blocks) {
        String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(blocks.get(0)).getPath().replace("deepslate_", "");
        var level = net.minecraft.client.Minecraft.getInstance().level;
        return level != null && Integer.valueOf(-52).equals(RARE_LEVEL.get(id)) ? level.getMinY() + ABOVE_LAVA : Integer.MIN_VALUE;
    }

    /** A list whose contains() is a set lookup (Baritone checks every candidate against it). */
    private static final class FastList extends ArrayList<BlockPos> {
        private final java.util.Set<BlockPos> set = new java.util.HashSet<>();
        /** In the Nether also what a rule leaves out; else null. */
        private final NetherWatch.LeaveOut rule;

        FastList(java.util.Collection<BlockPos> c) { super(c); set.addAll(c); rule = c instanceof NetherWatch.LeaveOut l ? l : null; }

        @Override public boolean add(BlockPos p) { set.add(p.immutable()); return super.add(p); }

        @Override public boolean contains(Object o) { return o instanceof BlockPos p && (set.contains(p.immutable()) || rule != null && rule.contains(p)); }
    }

    private static boolean blacklist(Object mineProcess, java.util.Set<BlockPos> never) {
        try {
            java.lang.reflect.Field found = null;
            int lists = 0;
            for (java.lang.reflect.Field f : mineProcess.getClass().getDeclaredFields()) {
                if (f.getType() != List.class || !f.getGenericType().getTypeName().contains("BlockPos")) continue;
                if (++lists == 2) { found = f; break; }
            }
            if (found == null) return false;
            found.setAccessible(true);
            @SuppressWarnings("unchecked") List<BlockPos> old = (List<BlockPos>) found.get(mineProcess);
            FastList fl = new FastList(never);
            if (old != null) for (BlockPos p : old) fl.add(p);
            found.set(mineProcess, fl);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /** Walk until standing next to (or on, or under) the block at p. */
    static void getTo(BlockPos p) {
        run(() -> { BaritoneAPI.getSettings().allowDownward.value = !careful; b().getCustomGoalProcess().setGoalAndPath(new GoalGetToBlock(p)); });
    }

    /** Walk until the feet are in the cell p; {@code down}: it may dig straight down (off a pillar). */
    static void stand(BlockPos p, boolean down) {
        run(() -> { BaritoneAPI.getSettings().allowDownward.value = down; b().getCustomGoalProcess().setGoalAndPath(new baritone.api.pathing.goals.GoalBlock(p)); });
    }

    /** Blocks Baritone may not dig at all (blocksToAvoidBreaking only makes them dear); {@link Saved#restore} undoes it. */
    static void neverBreak(List<Block> l) {
        Settings s = BaritoneAPI.getSettings();
        List<Block> n = new ArrayList<>(s.blocksToDisallowBreaking.value);
        for (Block b : l) if (!n.contains(b)) n.add(b);
        s.blocksToDisallowBreaking.value = n;
    }

    private static List<Block> avoidBefore;

    /** Baritone does not walk through nether portals (its way round one must not end in the other dimension). */
    static void avoidPortals(boolean on) {
        Settings s = BaritoneAPI.getSettings();
        if (on && avoidBefore == null) {
            avoidBefore = s.blocksToAvoid.value;
            List<Block> l = new ArrayList<>(avoidBefore);
            l.add(net.minecraft.world.level.block.Blocks.NETHER_PORTAL);
            s.blocksToAvoid.value = l;
        } else if (!on && avoidBefore != null) { s.blocksToAvoid.value = avoidBefore; avoidBefore = null; }
    }

    private static boolean careful;
    private static Object[] carefulBefore;

    /** Over a lava sea: no jumps over gaps, no drop over 3, no cutting a corner downwards, no digging straight down (the user's settings come back with off). */
    static void careful(boolean on) {
        Settings s = BaritoneAPI.getSettings();
        if (on && !careful) {
            carefulBefore = new Object[] {s.allowParkour.value, s.allowParkourPlace.value, s.allowParkourAscend.value, s.allowDiagonalDescend.value, s.allowOvershootDiagonalDescend.value, s.maxFallHeightNoWater.value};
            s.allowParkour.value = s.allowParkourPlace.value = s.allowParkourAscend.value = s.allowDiagonalDescend.value = s.allowOvershootDiagonalDescend.value = false;
            s.maxFallHeightNoWater.value = 3;
        } else if (!on && careful) {
            s.allowParkour.value = (Boolean) carefulBefore[0];
            s.allowParkourPlace.value = (Boolean) carefulBefore[1];
            s.allowParkourAscend.value = (Boolean) carefulBefore[2];
            s.allowDiagonalDescend.value = (Boolean) carefulBefore[3];
            s.allowOvershootDiagonalDescend.value = (Boolean) carefulBefore[4];
            s.maxFallHeightNoWater.value = (Integer) carefulBefore[5];
        }
        careful = on;
    }

    /** Whether Baritone goes looking, as far as it likes, when it knows no block of the kind ({@link Saved} has the user's). */
    static void explore(boolean may) { BaritoneAPI.getSettings().exploreForBlocks.value = may; }

    /** Walk to the column x, z (any height). */
    static void walkXZ(int x, int z) {
        // a long walk must not dig itself down (seen: a bare-handed shaft at y -6, lava came down it)
        run(() -> { BaritoneAPI.getSettings().allowDownward.value = false; b().getCustomGoalProcess().setGoalAndPath(new GoalXZ(x, z)); });
    }

    /** Whether Baritone may move things in the inventory (it keeps its pickaxe on the hotbar, every tick, also when it does not walk). */
    static void inventory(boolean may) { BaritoneAPI.getSettings().allowInventory.value = may; }

    /**
     * Sets what Baritone may do from now on; when that takes something away while a path is under way, the last order
     * is given again, so the path is made anew under the new rules (a path made outside the base may dig through it).
     */
    static void rules(boolean mayBreak, boolean mayPlace) {
        Settings s = BaritoneAPI.getSettings();
        boolean less = (s.allowBreak.value && !mayBreak) || (s.allowPlace.value && !mayPlace);
        if (s.allowBreak.value == mayBreak && s.allowPlace.value == mayPlace) return;
        s.allowBreak.value = mayBreak;
        s.allowPlace.value = mayPlace;
        if (less && last != null && (mining() || walking())) {
            b().getPathingBehavior().cancelEverything();
            last.run();
        }
    }

    static boolean mining() {
        return b().getMineProcess().isActive();
    }

    /** Walk to somewhere at least {@code dist} blocks from p (Baritone never paths through lava). */
    static void runAwayFrom(BlockPos p, int dist) {
        run(() -> b().getCustomGoalProcess().setGoalAndPath(new GoalRunAway(dist, p)));
    }

    static void walkNear(BlockPos p, int range) {
        run(() -> { BaritoneAPI.getSettings().allowDownward.value = !careful; b().getCustomGoalProcess().setGoalAndPath(new GoalNear(p, range)); });
    }

    /** Baritone is still executing a path (also one it was told to cancel but is finishing a movement of). */
    static boolean pathing() {
        return b().getPathingBehavior().isPathing();
    }

    static boolean walking() {
        return b().getCustomGoalProcess().isActive();
    }

    static void allowPlace(boolean on) {
        BaritoneAPI.getSettings().allowPlace.value = on;
    }

    /** The items Baritone may put down as scaffolding while it walks and mines. */
    static void throwaway(List<net.minecraft.world.item.Item> items) {
        BaritoneAPI.getSettings().acceptableThrowawayItems.value = new ArrayList<>(items);
    }

    /** While {@link #hold} is on, Baritone stands still at the next safe point and keeps what it was doing (its own way to be paused: a
     *  process of higher priority that is temporary, so the mining or walking process under it is not told that it lost control). */
    private static final class Hold implements baritone.api.process.IBaritoneProcess {
        boolean on;
        @Override public boolean isActive() { return on; }
        @Override public baritone.api.process.PathingCommand onTick(boolean calcFailed, boolean safe) {
            return new baritone.api.process.PathingCommand(null, baritone.api.process.PathingCommandType.REQUEST_PAUSE);
        }
        @Override public boolean isTemporary() { return true; }
        @Override public void onLostControl() { }
        @Override public double priority() { return DEFAULT_PRIORITY + 10; }
        @Override public String displayName0() { return "MCB care"; }
    }
    private static Hold hold;

    /** Baritone stands still (true) or goes on with what it was doing (false). */
    static void hold(boolean on) {
        if (hold == null) {
            if (!on) return;
            hold = new Hold();
            b().getPathingControlManager().registerProcess(hold);
        }
        hold.on = on;
    }

    static void cancel() {
        last = null;
        IBaritone x = b();
        x.getPathingBehavior().cancelEverything();
        x.getInputOverrideHandler().clearAllKeys();
    }

    /** The user's settings while a run changes them; {@link #restore} puts them back. */
    static final class Saved {
        final boolean allowBreak, allowPlace, allowInventory, autoTool, exploreForBlocks, allowDownward;
        final int legitMineY;
        final List<Block> avoidBreaking, neverBreak;
        final List<net.minecraft.world.item.Item> throwaway;

        Saved() {
            Settings s = BaritoneAPI.getSettings();
            allowBreak = s.allowBreak.value;
            allowPlace = s.allowPlace.value;
            allowInventory = s.allowInventory.value;
            allowDownward = s.allowDownward.value;
            autoTool = s.autoTool.value;
            exploreForBlocks = s.exploreForBlocks.value;
            legitMineY = s.legitMineYLevel.value;
            userMinY = s.minYLevelWhileMining.value;
            avoidBreaking = new ArrayList<>(s.blocksToAvoidBreaking.value);
            neverBreak = s.blocksToDisallowBreaking.value;
            throwaway = new ArrayList<>(s.acceptableThrowawayItems.value);
        }

        /** Saves the user's settings and sets what gathering needs: break, place, use the inventory, pick the tool. */
        static Saved apply(List<Block> keep) {
            Saved saved = new Saved();
            PathBorder.apply(System.getProperty("mcbc.pathBorder"));
            levelBeforeRare = null;
            Settings s = BaritoneAPI.getSettings();
            s.allowBreak.value = true;
            s.allowPlace.value = true;
            s.allowInventory.value = true;
            s.autoTool.value = true;
            s.exploreForBlocks.value = true;
            List<Block> avoid = new ArrayList<>(saved.avoidBreaking);
            for (Block k : keep) if (!avoid.contains(k)) avoid.add(k);
            s.blocksToAvoidBreaking.value = avoid;
            return saved;
        }

        void restore() {
            Settings s = BaritoneAPI.getSettings();
            s.allowBreak.value = allowBreak;
            s.allowPlace.value = allowPlace;
            s.allowInventory.value = allowInventory;
            s.allowDownward.value = allowDownward;
            s.autoTool.value = autoTool;
            s.exploreForBlocks.value = exploreForBlocks;
            s.legitMineYLevel.value = legitMineY;
            s.minYLevelWhileMining.value = userMinY;
            s.blocksToAvoidBreaking.value = avoidBreaking;
            s.blocksToDisallowBreaking.value = neverBreak;
            s.acceptableThrowawayItems.value = throwaway;
            PathBorder.restore();
        }
    }
}
