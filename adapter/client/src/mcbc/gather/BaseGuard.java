package mcbc.gather;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import mcb.gather.ChestGuard;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * The last line that keeps a gathering run off the player's base: while it is up, every client block break inside
 * the base is refused, and so is every block placed there (except next to the build box under the open sky, where the
 * run puts its stations and its chest). While the run looks into the containers, nothing is broken or placed anywhere.
 *
 * <p>The named farms of the world ({@link FarmStore}) are protected like the base, in their boxes and what is kept round them
 * ({@link mcb.gather.Farm#kept}), whether or not there is a base. The one exception is a harvest's own breaks ({@link #harvest}).</p>
 *
 * <p>Baritone is first kept from trying (no breaking or placing while the player is in the base); this guard is what
 * holds if it tries anyway.
 * Round containers the survey could not reach ({@link ChestGuard}) nothing built is broken and nothing is put down;
 * natural ground there may be broken (Baritone and the own walker take it only as a last resort: no way out else). The run reads {@link #refused()} to notice that Baritone went for the base's blocks.
 * Called from {@code AreaFenceMixin} on every break and use; no Baritone types here.</p>
 */
public final class BaseGuard {
    private static volatile BaseGuard active;
    private static final AtomicInteger REFUSED = new AtomicInteger();
    private static volatile BlockPos lastRefused;
    /** Cells inside a base where a block placement was let through (the run's temporary blocks and stations), in order. */
    private static final List<BlockPos> PLACED = new CopyOnWriteArrayList<>();

    static List<BlockPos> placed() { return PLACED; }

    /** The base, sideways (all heights): inclusive x0..x1, z0..z1. */
    final int x0, z0, x1, z1;
    /** The base's height range (its containers' heights, 24 below to 16 above); all heights when not set. */
    int yLo = Integer.MIN_VALUE, yHi = Integer.MAX_VALUE;
    /** Nothing broken or placed anywhere (looking into the containers). */
    final boolean everywhere;
    /** Where blocks may be placed even inside the base (the build box and a margin); null = nowhere. */
    final BlockPos placeMin, placeMax;
    /** How far below the margin blocks may also be placed: set only while the walk back is climbing (down to 12
     *  below the box floor, same footprint). */
    volatile int climbDepth;
    /** Round containers the survey could not reach. */
    ChestGuard chests = ChestGuard.NONE;
    /** Not a base but these cells (the shell round a portal in the Nether); null for a base. */
    private final java.util.Set<BlockPos> cells;

    /** Nothing broken in these cells, and nothing put into them. */
    BaseGuard(java.util.Set<BlockPos> cells) {
        this.cells = cells;
        x0 = z0 = 0; x1 = z1 = -1;
        everywhere = false;
        placeMin = placeMax = null;
    }
    /** What is kept of the world's named farms, as they were when the guard was made (they are not changed while a run holds the player). */
    final List<mcb.gather.Farm> farms = FarmStore.kept();
    /** The farm whose harvest this guard is up for (its canes on canes may be broken), and how the harvest sees the world. */
    mcb.gather.Farm harvest;
    mcb.gather.CaneHarvest.World canes;

    /** Blocks of the base that may be broken after all: the run is shut into a pocket (a cave-in) and this is the natural
     *  terrain round it ({@link ShutIn}). Empty at any other time. */
    volatile java.util.Set<BlockPos> dugOut = java.util.Set.of();

    BaseGuard(int x0, int z0, int x1, int z1, boolean everywhere, BlockPos placeMin, BlockPos placeMax) {
        this.x0 = x0; this.z0 = z0; this.x1 = x1; this.z1 = z1;
        this.everywhere = everywhere;
        this.placeMin = placeMin; this.placeMax = placeMax;
        cells = null;
    }

    /** The box of a half-built build while the run fetches what it ran out of: nothing broken in it and nothing put into it,
     *  with or without a base guard up (a walker walled in does not pillar or bridge there: the fetch fails instead). */
    private static volatile java.util.function.Predicate<BlockPos> standing;

    static void standing(java.util.function.Predicate<BlockPos> keep) { standing = keep; }

    private static boolean built(BlockPos p) { var s = standing; return s != null && s.test(p); }

    static void set(BaseGuard g) { active = g; }

    static void clear() { active = null; ownBox = null; escape = null; }

    /** A shulker box the run set down itself ({@link ShulkerCache}): it may be broken again wherever it stands. */
    static volatile BlockPos ownBox;

    static BaseGuard active() { return active; }

    /** Breaks and placements refused since the game started. */
    public static int refused() { return REFUSED.get(); }

    public static BlockPos lastRefused() { return lastRefused; }

    boolean inBase(int x, int z) {
        return x >= x0 && x <= x1 && z >= z0 && z <= z1;
    }

    boolean inBase(int x, int y, int z) {
        if (cells != null) return cells.contains(new BlockPos(x, y, z));
        return inBase(x, z) && mcb.gather.BaseArea.blockInHeights(y, yLo, yHi);
    }

    /** The bot digs its way out of a pit beside the base (GatherRun.stuckInStrip). */
    static volatile boolean diggingOut;

    /** While it does, a block of the base: Baritone may break then, and would plan through the base, where every break is refused (its path search asks, on its own thread). */
    public static boolean notThisWay(int x, int y, int z) {
        BaseGuard g = active;
        return diggingOut && g != null && g.inBase(x, y, z);
    }

    /** In a zone round an unreached container now (Baritone's path search asks, on its own thread). */
    public static boolean chestCovers(int x, int y, int z) {
        BaseGuard g = active;
        return g != null && g.chests.covers(x, y, z);
    }

    /** Whether no block is put down there for an unreached container's sake: in a zone and not beside the build box. */
    public static boolean chestForbidsPlace(int x, int y, int z) {
        BaseGuard g = active;
        return g != null && g.chests.covers(x, y, z) && !(g.placeMin != null && x >= g.placeMin.getX() && x <= g.placeMax.getX()
            && y >= g.placeMin.getY() - g.climbDepth && y <= g.placeMax.getY() && z >= g.placeMin.getZ() && z <= g.placeMax.getZ());
    }

    /** Whether breaking the block there is refused for an unreached container's sake: the container itself, or
     *  something built in its zone. */
    public static boolean chestForbids(int x, int y, int z, BlockState s) {
        BaseGuard g = active;
        return g != null && (g.chests.holds(x, y, z) || g.chests.covers(x, y, z) && !mcbc.GatherBridge.natural(s));
    }

    private static boolean chestForbids(BlockPos p) {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null && chestForbids(p.getX(), p.getY(), p.getZ(), mc.level.getBlockState(p));
    }

    /** In the base's heights and sides, or in an unreached container's zone: no block is put down there but beside the box. */
    private boolean guarded(BlockPos p) {
        return inBase(p.getX(), p.getY(), p.getZ()) || chests.covers(p.getX(), p.getY(), p.getZ());
    }

    boolean inFarm(int x, int y, int z) {
        return mcb.gather.Farm.at(farms, x, y, z) != null;
    }

    /** Nothing may be broken at the cell (the harvest's own canes apart). */
    boolean protects(int x, int y, int z) {
        return everywhere || inBase(x, y, z) || inFarm(x, y, z);
    }

    /** The farm of the guard now up whose kept volume is within {@code pad} of p (that volume, under the farm's name), or null. */
    static mcb.gather.Farm farmNear(BlockPos p, int pad) {
        BaseGuard g = active;
        if (g != null) for (mcb.gather.Farm f : g.farms) if (f.near(p.getX(), p.getY(), p.getZ(), pad)) return f;
        return null;
    }

    private boolean harvests(BlockPos p) {
        if (harvest != null && mcb.gather.Farm.TREES.equals(harvest.kind()))   // (a tree farm: its logs, nothing else)
            return harvest.contains(p.getX(), p.getY(), p.getZ()) && (net.minecraft.client.Minecraft.getInstance().level.getBlockState(p).is(net.minecraft.tags.BlockTags.LOGS)
                // (and leaves: a short oak's are cut, once, where a drop lies behind them)
                || net.minecraft.client.Minecraft.getInstance().level.getBlockState(p).is(net.minecraft.tags.BlockTags.LEAVES));
        if (harvest != null && mcb.gather.Farm.COBBLE.equals(harvest.kind()))   // (a generator: what forms in its box)
            return harvest.contains(p.getX(), p.getY(), p.getZ()) && FarmRun.formed(net.minecraft.client.Minecraft.getInstance(), p);
        return harvest != null && mcb.gather.CaneHarvest.mayBreak(harvest, canes, p.getX(), p.getY(), p.getZ());
    }

    /** (own walker) Would a block put down at p be allowed by the guard? */
    boolean placeOk(BlockPos p) {
        // as allowsUse decides for a block put down at p (the open-sky rule inside the base included)
        Minecraft mc = Minecraft.getInstance();
        return !built(p) && placeAllowed(p) && (everywhere || !guarded(p) || (mc.level != null && mc.level.canSeeSky(p)));
    }

    /** (own walker) Whether a block may be put down at p now, guard or none. */
    static boolean mayPlace(BlockPos p) {
        BaseGuard g = active;
        return !built(p) && (g == null || g.placeOk(p));
    }

    private boolean placeAllowed(BlockPos p) {
        if (everywhere || inFarm(p.getX(), p.getY(), p.getZ())) return false;
        if (!guarded(p)) return true;
        return placeMin != null && p.getX() >= placeMin.getX() && p.getX() <= placeMax.getX() && p.getY() >= placeMin.getY() - climbDepth
            && p.getY() <= placeMax.getY() && p.getZ() >= placeMin.getZ() && p.getZ() <= placeMax.getZ();
    }

    private static boolean refuse(BlockPos p) {
        REFUSED.incrementAndGet();
        lastRefused = p.immutable();
        return false;
    }

    /** Whether the guard would refuse a break at p (without counting it): the own miner leaves those alone. */
    public static boolean wouldRefuse(BlockPos p) {
        BaseGuard g = active;
        return built(p) || g != null && (g.everywhere || g.guarded(p) && !p.equals(ownBox) && !g.dugOut.contains(p) || g.chests.holds(p.getX(), p.getY(), p.getZ()) || g.inFarm(p.getX(), p.getY(), p.getZ())) && !g.harvests(p);
    }

    /** Whether {@link #allowsBreak} would refuse a break at p, without counting it (natural ground beside an unreached container may be broken). */
    static boolean refusesBreak(BlockPos p) {
        BaseGuard g = active;
        return built(p) || g != null && (g.everywhere || g.inBase(p.getX(), p.getY(), p.getZ()) && !p.equals(ownBox) && !g.dugOut.contains(p) || g.inFarm(p.getX(), p.getY(), p.getZ()) || chestForbids(p));
    }

    /** Whether the guard up now keeps this very cell (the shell in the Nether; never a base): Baritone's planner asks, from its own thread. */
    public static boolean keepsCell(int x, int y, int z) {
        BaseGuard g = active;
        return g != null && g.cells != null && g.cells.contains(new BlockPos(x, y, z));
    }

    /** The one block being dug to get away from lava (GatherRun.escapeTick, which asks {@link #escapeOk} anew every tick), or null. */
    static volatile BlockPos escape;

    /**
     * Lava has reached the bot and there is no other way out: natural ground may be broken, in the base too. Never anything built, no
     * container, nothing of a standing build or a kept shell, and no block that something built hangs on or stands on.
     */
    static boolean escapeOk(net.minecraft.world.level.Level level, BlockPos p) {
        BaseGuard g = active;
        if (built(p) || g != null && (g.cells != null || g.chests.holds(p.getX(), p.getY(), p.getZ()))) return false;
        BlockState s = level.getBlockState(p);
        if (!mcbc.GatherBridge.natural(s) || s.getMenuProvider(level, p) != null || s.getDestroySpeed(level, p) < 0) return false;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
            BlockPos q = p.relative(d);
            BlockState n = level.getBlockState(q);
            if (!n.isAir() && !n.canBeReplaced() && !mcbc.GatherBridge.natural(n) && !n.isCollisionShapeFullBlock(level, q)) return false;
        }
        return true;
    }

    /** Whether the client may break the block at {@code p} now. */
    public static boolean allowsBreak(BlockPos p) {
        if (p.equals(escape)) return true;
        if (built(p)) return refuse(p);
        BaseGuard g = active;
        if (g == null) return true;
        if ((g.everywhere || g.inBase(p.getX(), p.getY(), p.getZ()) && !p.equals(ownBox) && !g.dugOut.contains(p) || g.inFarm(p.getX(), p.getY(), p.getZ()) || chestForbids(p)) && !g.harvests(p)) return refuse(p);
        return true;
    }

    /** Doors, gates, buttons and the like: a click with a block in the main hand works them and puts nothing down (one in the off
     *  hand would be put down: the off hand's click does not work them). */
    private static boolean usedByHand(BlockState s) {
        var b = s.getBlock();
        if (b instanceof net.minecraft.world.level.block.DoorBlock d) return d.type().canOpenByHand();
        if (b instanceof net.minecraft.world.level.block.TrapDoorBlock) return b != net.minecraft.world.level.block.Blocks.IRON_TRAPDOOR;
        return b instanceof net.minecraft.world.level.block.FenceGateBlock || b instanceof net.minecraft.world.level.block.ButtonBlock
            || b instanceof net.minecraft.world.level.block.LeverBlock || b instanceof net.minecraft.world.level.block.BedBlock
            || b instanceof net.minecraft.world.level.block.EnderChestBlock;
    }

    /**
     * Whether a use on a block may go ahead: refused only when it would put a block down where the guard forbids it
     * (a block item in hand, and the block clicked is not one that opens).
     */
    public static boolean allowsUse(Player player, InteractionHand hand, BlockHitResult hit) {
        BaseGuard g = active;
        if (g == null && standing == null) return true;
        if (!(player.getItemInHand(hand).getItem() instanceof BlockItem)) return true;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return true;
        BlockPos pos = hit.getBlockPos();
        BlockState s = mc.level.getBlockState(pos);
        if (!player.isSecondaryUseActive() && (hand == InteractionHand.MAIN_HAND && usedByHand(s) || s.getMenuProvider(mc.level, pos) != null)) return true;   // it opens
        BlockPos target = s.canBeReplaced() ? pos : pos.relative(hit.getDirection());
        if (built(target)) return refuse(target);
        if (g == null) return true;
        // (a tree farm's replanting: a sapling into an empty cell of its box, the one thing its harvest puts down)
        if (g.harvest != null && mcb.gather.Farm.TREES.equals(g.harvest.kind()) && g.harvest.contains(target.getX(), target.getY(), target.getZ())
            && ((BlockItem) player.getItemInHand(hand).getItem()).getBlock() instanceof net.minecraft.world.level.block.SaplingBlock) return true;
        if (g.placeAllowed(target) && (g.everywhere || !g.guarded(target) || mc.level.canSeeSky(target))) {
            if (g.inBase(target.getX(), target.getY(), target.getZ())) PLACED.add(target.immutable());
            return true;
        }
        return refuse(target);
    }
}
