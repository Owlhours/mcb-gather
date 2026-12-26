package mcbc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.mojang.brigadier.context.CommandContext;
import mcb.build.StateInfo;
import mcb.schem.Schem;
import mcbc.gather.GatherRun;
import mcbc.gather.Storage;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** What gathering ({@link GatherRun}) needs from the builder: the bill of materials, and a build started at once. */
public final class GatherBridge {
    private GatherBridge() { }

    /** The kinds of temporary block gathering gets (the first the build doesn't use). */
    private static final String[] LOOSE = {"dirt", "cobblestone", "coarse_dirt"};

    /** (farms) {@code /mcbc gather ... with <item>}: gathered or crafted besides what the build needs; null: nothing. */
    static Item extra;
    /** {@link #goal(Minecraft, Schem, BlockPos, boolean, Storage, Gaps)} with nothing left out for want of a source. */
    public static Goal goal(Minecraft mc, Schem schem, BlockPos origin, boolean lessSupply, Storage storage) { return goal(mc, schem, origin, lessSupply, storage, new Gaps()); }

    /**
     * What the build at {@code origin} still needs (as /mcbc build counts it), plus its temporary blocks ({@link #tempCount}); with
     * {@code lessSupply}, less what the supply containers are known to hold (without the base's storage; with it, the
     * run counts the supply containers itself). What the build leaves out ({@link mcb.build.LeftOut}) is not in it: blocks
     * no player gets in survival, when none is carried, in a supply container or in {@code storage} (may be null), and {@code gaps}.
     */
    public static Goal goal(Minecraft mc, Schem schem, BlockPos origin, boolean lessSupply, Storage storage, Gaps gaps) {
        Job job = new Job(mc, "gather", schem, origin.getX(), origin.getY(), origin.getZ(), new ArrayList<>(), setup(java.util.Set.of(), 0));
        Map<Item, Integer> out = new LinkedHashMap<>();
        gaps.into(job);
        SupplyStock.Stock supply = SupplyStock.stock(SupplyBook.at(McbcBridge.supplies(), origin, schem.sx, schem.sy, schem.sz)), stock = lessSupply ? supply : null;
        job.grassStored = supply.count(net.minecraft.world.item.Items.GRASS_BLOCK)
            + (storage == null ? 0 : storage.countOwn(net.minecraft.world.item.Items.GRASS_BLOCK));
        Preview.Plan plan = job.plan(i -> { Item it = mcb.mc.BlockFacts.item(i); return supply.count(it) > 0 || storage != null && storage.has(it); },
            i -> { Item it = mcb.mc.BlockFacts.item(i); return Math.max(supply.count(it), storage == null ? 0 : storage.count(it)); });
        for (var e : plan.need.entrySet()) {
            Item it = mcb.mc.BlockFacts.item(e.getKey());
            int n = e.getValue() - (stock == null ? 0 : stock.count(it));
            if (n > 0) out.merge(it, n, Integer::sum);
        }
        java.util.Set<Item> build = new java.util.HashSet<>(out.keySet());
        // (the water the build pours takes buckets: without them a farm built from nothing got no water)
        int water = plan.waterBuckets - (stock == null ? 0 : stock.count(Items.WATER_BUCKET));
        if (water > 0) out.merge(Items.WATER_BUCKET, water, Integer::sum);
        addWorkTools(mc, plan.toolCells, supply, stock, storage, out);
        for (String l : LOOSE) {
            int def = StateInfo.defaultState(l);
            if (mcb.build.Site.uses(job.target, def) || l.equals("dirt") && job.grassText != null   // (grass cells built with dirt: dirt is one of the build's blocks then)
                    || job.fill != null && job.fill.need().containsKey(StateInfo.item[def])) continue;
            Item it = mcb.mc.BlockFacts.item(StateInfo.item[def]);
            out.merge(it, tempCount(schem), Integer::sum);
            break;
        }
        if (extra != null && supply.count(extra) == 0 && (storage == null || !storage.has(extra))) out.merge(extra, 1, Integer::sum);
        out.remove(Items.AIR);
        java.util.Set<Item> fillers = new java.util.HashSet<>();
        if (job.fill != null) for (int i : job.fill.chosen()) fillers.add(mcb.mc.BlockFacts.item(i));
        return new Goal(out, plan.leftOut, job.grassText, build, plan.toolCells[3] + plan.toolCells[4] > 0, fillers);
    }

    /** (MCB_TOOLWORK) The hoe and the shovel for the build's farmland and dirt paths ({@link mcb.gather.WorkTools}); none when a supply container has one. */
    private static void addWorkTools(Minecraft mc, int[] cells, SupplyStock.Stock supply, SupplyStock.Stock less, Storage storage, Map<Item, Integer> out) {
        for (int kind = 3; kind <= 4; kind++) {
            if (cells[kind] == 0) continue;
            String suffix = kind == 4 ? "_hoe" : "_shovel";
            Map<String, Integer> left = new java.util.HashMap<>(), carried = new java.util.HashMap<>();
            for (int i = 0; i < 36; i++) {
                var s = mc.player.getInventory().getItem(i);
                String id = s.isEmpty() ? "" : mcbc.gather.GameFacts.id(s.getItem());
                if (id.endsWith(suffix)) { left.merge(id, s.getMaxDamage() - s.getDamageValue(), Integer::sum); carried.merge(id, 1, Integer::sum); }
            }
            var e = mcb.gather.WorkTools.goal(suffix, cells[kind], left, carried, id -> { Item it = toolItem(id); return supply.count(it) > 0 || storage != null && storage.has(it); });
            Item it = toolItem(e.getKey());
            int n = e.getValue() - (less == null ? 0 : less.count(it));
            if (n > 0) out.merge(it, n, Math::max);
        }
    }
    private static Item toolItem(String id) { return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(id)); }

    /** Items to have before the build starts, what the build leaves out and which grass cells are built with dirt (for the player; null: nothing), which of the items it is made of, whether soil
     *  needs a tool, and which items were chosen as fillers for its item filters (another kind does as well). */
    public record Goal(Map<Item, Integer> items, String leftOut, String grass, java.util.Set<Item> build, boolean tools, java.util.Set<Item> fillers) { }

    /** What can't be had here: item -> how many, and why; and the fillers for item filters that can't, for which another is taken. */
    public record Gaps(Map<Item, Integer> items, Map<Item, String> why, java.util.Set<Item> noFiller) {
        public Gaps() { this(new LinkedHashMap<>(), new java.util.HashMap<>(), new java.util.HashSet<>()); }

        /** (an item that is short is left out of the containers before it is left out of the blocks) */
        void into(Job job) {
            for (Item it : noFiller) job.noFiller.add(mcb.mc.BlockFacts.itemId(it));
            if (job.fill != null) job.fill.fillers(it -> 0, job.noFiller::contains);   // (a filter with no filler chosen asks for nothing)
            Map<Integer, Integer> fill = job.fill == null ? Map.of() : job.fill.need();
            items.forEach((it, n) -> {
                int id = mcb.mc.BlockFacts.itemId(it), in = Math.min(n, fill.getOrDefault(id, 0));
                if (in > 0) job.fillLack.put(id, in);
                if (n > in) job.gaps.put(id, n - in);
            });
            why.forEach((it, w) -> job.gapWhy.put(mcb.mc.BlockFacts.itemId(it), w));
        }

        /** The player was shown at least this many of each. */
        boolean within(Gaps shown) {
            for (var e : items.entrySet()) if (e.getValue() > shown.items.getOrDefault(e.getKey(), 0)) return false;
            return true;
        }
    }

    /** -Dmcbc.gaps (MCBC_GAPS): what to do when some of a build can't be had. ask: show the list, and the same command again builds the rest;
     *  yes: that, also when the list has grown since it was shown (tests); no: do not start. */
    public static String gapsMode() { return System.getProperty("mcbc.gaps", System.getenv().getOrDefault("MCBC_GAPS", "ask")).toLowerCase(java.util.Locale.ROOT); }

    /**
     * How many temporary blocks this build needs: the one place the goal, the choice of the kind and the builder's start check take it from.
     * -Dmcbc.tempCount=n: how many of them a dry run of this build had out at once (TempDryRun, the loose blocks); without it the same for every build.
     */
    public static int tempCount(Schem schem) { return mcb.gather.TempBlocks.toBring(Integer.getInteger("mcbc.tempCount", 0)); }

    /** The temporary-block kinds gathering may use for this build (dirt, cobblestone: those the build does not use). */
    public static List<String> tempKinds(Schem schem, boolean grassAsDirt) {
        mcb.build.Target target = new mcb.build.Target(schem);
        List<String> out = new ArrayList<>();
        for (String l : new String[] {"dirt", "cobblestone"}) if (!mcb.build.Site.uses(target, StateInfo.defaultState(l)) && !(grassAsDirt && l.equals("dirt"))) out.add(l);
        return out;
    }

    /** -Dmcbc.gatherClearSite=false: /mcbc gather without x y z builds right ahead, as /mcbc build does. */
    static final boolean CLEAR_SITE = !"false".equals(System.getProperty("mcbc.gatherClearSite"));

    /**
     * For a gather with no x y z: the nearest origin to {@code ahead} (within 32 sideways, 3 up or down) whose box, one
     * block around it and one above, holds nothing but air and plants, standing on full blocks that are not leaves or
     * logs. The builder can't always clear natural blocks out of a box (leaves it stands on, terrain, snow layers), and a
     * gathered build starts from nothing, so it may as well start on open ground. Null if there is none.
     */
    static final int R = 32;
    // (mud: Baritone does not walk on it - its walk rules name soul sand, also 14/16 high, but not mud. In a flat world
    // Baritone went round a mud square instead of across; a walk back over a
    // mangrove swamp's mud found no path. So no box goes on mud, and no walk-back cell either.)

    static BlockPos openSite(Minecraft mc, Schem schem, BlockPos ahead, mcb.gather.ChestGuard keepOff) {
        var level = mc.level;
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (int dx = -R; dx <= R; dx++) for (int dz = -R; dz <= R; dz++) {
            double d0 = dx * dx + dz * dz;
            if (d0 > R * R || d0 >= bd) continue;
            for (int dy : new int[] {0, -1, 1, -2, 2, -3, 3}) {
                double d = d0 + dy * dy * 4;
                if (d >= bd) continue;
                BlockPos o = ahead.offset(dx, dy, dz);
                if (nearChest(keepOff, schem, o, ahead)) continue;
                if (openAt(level, schem, o)) { best = o; bd = d; break; }
            }
        }
        return best;
    }

    /**
     * When no open site is found: the origin within R sideways and 3 up or down whose box (and the layer above it) holds
     * the fewest blocks other than air and plants, standing on full blocks that are not leaves or logs; the nearest of
     * those. The box moves only into untouched ground (see natural): its floor, the box and the ring round it hold no
     * fluid and nothing a player or a village built, or the clear would break a house the player was not looking at. Straight ahead in a hillside or a wood the box is often buried, and the builder's clear
     * cannot get at a block with no open face ("could not be cleared": all 7 wrong-cells failures of one test
     * series); a spot a few blocks away often has nothing in the way. Null if no origin qualifies.
     */
    static BlockPos leastBlocks(Minecraft mc, Schem schem, BlockPos ahead, mcb.gather.ChestGuard keepOff) {
        var level = mc.level;
        BlockPos best = null;
        int bn = Integer.MAX_VALUE;
        double bd = Double.MAX_VALUE;
        for (int dx = -R; dx <= R; dx++) for (int dz = -R; dz <= R; dz++) {
            double d0 = dx * dx + dz * dz;
            if (d0 > R * R) continue;
            for (int dy = -3; dy <= 3; dy++) {
                double d = d0 + dy * dy * 4;
                BlockPos o = ahead.offset(dx, dy, dz);
                if (nearChest(keepOff, schem, o, ahead)) continue;
                int n = blocksIn(level, schem, o, d < bd ? bn : bn - 1, true);
                if (n < 0) continue;
                if (n < bn || d < bd) { best = o; bn = n; bd = d; }
            }
        }
        // (seen: straight ahead held nothing, and was refused only for its ground or the ring round it; a spot with 9
        // blocks 29 blocks away then failed) ahead stays unless the other spot holds fewer blocks
        int an = blocksIn(level, schem, ahead, Integer.MAX_VALUE, false);
        if (best != null && an >= 0 && an <= bn) { McbcMod.event("no open site within " + R + ": the box stays ahead, " + ahead.toShortString() + " (" + an + " blocks in it)"); return null; }
        if (best != null) McbcMod.event("no open site within " + R + ": the box goes where it holds the fewest blocks (" + bn + "), " + best.toShortString() + " (ahead was " + ahead.toShortString() + ")");
        return best;
    }

    /** The blocks other than air and plants in the box at o and the layer above it; -1 if the box may not go there or
     *  holds more than {@code max}. With {@code ground} (a box moved away from straight ahead), also -1 unless it stands
     *  on full blocks that are not leaves or logs, everything in the floor, the box and the ring round them is natural
     *  (logs only in the ring: a box holding a trunk and one holding a log wall look the same) and there is no fluid. */
    private static int blocksIn(net.minecraft.client.multiplayer.ClientLevel level, Schem schem, BlockPos o, int max, boolean ground) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        int n = 0, ring = ground ? 1 : 0;
        for (int x = -ring; x < schem.sx + ring; x++) for (int z = -ring; z < schem.sz + ring; z++) {
            boolean inside = x >= 0 && x < schem.sx && z >= 0 && z < schem.sz;
            q.set(o.getX() + x, o.getY() - 1, o.getZ() + z);
            if (!level.hasChunkAt(q)) return -1;
            var g = level.getBlockState(q);
            if (ground) {
                if (inside && (!g.isFaceSturdy(level, q, net.minecraft.core.Direction.UP) || g.is(net.minecraft.tags.BlockTags.LEAVES) || g.is(net.minecraft.tags.BlockTags.LOGS) || g.is(net.minecraft.world.level.block.Blocks.MUD))) return -1;
                if (!g.getFluidState().isEmpty() || !g.isAir() && !g.canBeReplaced() && !natural(g) && !(!inside && g.is(net.minecraft.tags.BlockTags.LOGS))) return -1;
            }
            for (int y = 0; y <= schem.sy; y++) {
                q.set(o.getX() + x, o.getY() + y, o.getZ() + z);
                var s = level.getBlockState(q);
                if (s.isAir()) continue;
                if (!s.getFluidState().isEmpty()) return -1;
                // (a snow layer does not count: the builder clears it; seen: the box ahead held one, and the fallback moved
                // the box 28 blocks for that to a spot where the build failed, where straight ahead passes)
                if (s.canBeReplaced()) continue;
                if (ground && !natural(s) && !(!inside && s.is(net.minecraft.tags.BlockTags.LOGS))) return -1;
                if (inside && ++n > max) return -1;
            }
        }
        return n;
    }

    /** Blocks worldgen puts in the overworld's ground and on it, and that players rarely build with: what a box moved
     *  away from straight ahead may break. Leaves count only if they grew (not placed by hand). */
    public static boolean natural(net.minecraft.world.level.block.state.BlockState s) {
        if (s.is(net.minecraft.tags.BlockTags.LEAVES))
            return !s.hasProperty(net.minecraft.world.level.block.LeavesBlock.PERSISTENT) || !s.getValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT);
        return s.is(net.minecraft.tags.BlockTags.OVERWORLD_CARVER_REPLACEABLES) || s.is(net.minecraft.tags.BlockTags.GOLD_ORES)
            || s.is(net.minecraft.tags.BlockTags.SMALL_FLOWERS)
            || NATURAL.contains(s.getBlock());
    }

    private static final java.util.Set<net.minecraft.world.level.block.Block> NATURAL = java.util.Set.of(
        net.minecraft.world.level.block.Blocks.CLAY, net.minecraft.world.level.block.Blocks.DRIPSTONE_BLOCK, net.minecraft.world.level.block.Blocks.POINTED_DRIPSTONE,
        net.minecraft.world.level.block.Blocks.BROWN_MUSHROOM, net.minecraft.world.level.block.Blocks.RED_MUSHROOM, net.minecraft.world.level.block.Blocks.SUGAR_CANE,
        net.minecraft.world.level.block.Blocks.CACTUS, net.minecraft.world.level.block.Blocks.BAMBOO, net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH,
        net.minecraft.world.level.block.Blocks.COAL_ORE, net.minecraft.world.level.block.Blocks.REDSTONE_ORE, net.minecraft.world.level.block.Blocks.LAPIS_ORE,
        net.minecraft.world.level.block.Blocks.DIAMOND_ORE, net.minecraft.world.level.block.Blocks.EMERALD_ORE);

    private static boolean openAt(net.minecraft.client.multiplayer.ClientLevel level, Schem schem, BlockPos o) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int x = -1; x <= schem.sx; x++) for (int z = -1; z <= schem.sz; z++) {
            q.set(o.getX() + x, o.getY() - 1, o.getZ() + z);
            if (!level.hasChunkAt(q)) return false;
            var g = level.getBlockState(q);
            if (!g.isFaceSturdy(level, q, net.minecraft.core.Direction.UP) || g.is(net.minecraft.tags.BlockTags.LEAVES) || g.is(net.minecraft.tags.BlockTags.LOGS) || g.is(net.minecraft.world.level.block.Blocks.MUD)) return false;
            for (int y = 0; y <= schem.sy; y++) {
                q.set(o.getX() + x, o.getY() + y, o.getZ() + z);
                var s = level.getBlockState(q);
                if (s.isAir()) continue;
                if (!s.canBeReplaced() || !s.getFluidState().isEmpty() || s.getBlock() instanceof net.minecraft.world.level.block.SnowLayerBlock) return false;
            }
        }
        return true;
    }

    /** Whether cell c is within {@code margin} of the build box. */
    public static boolean inBox(Schem schem, BlockPos origin, BlockPos c, int margin) {
        return c.getX() >= origin.getX() - margin && c.getX() < origin.getX() + schem.sx + margin
            && c.getZ() >= origin.getZ() - margin && c.getZ() < origin.getZ() + schem.sz + margin
            && c.getY() >= origin.getY() - 1 - margin && c.getY() < origin.getY() + schem.sy + margin;
    }

    /** Why the build at {@code origin} would not start with the supply containers there are ({@link #startBuild} asks the same
     *  after the gathering), or null. Null too while one of them is in a chunk not loaded now. */
    public static String layoutProblem(Minecraft mc, String name, Schem schem, BlockPos origin, java.util.Collection<BlockPos> from) {
        // (ClientLevel.hasChunk says yes to every chunk)
        for (BlockPos p : from) if (!LocalClient.loaded(mc.level, p.getX(), p.getZ())) return null;
        return new Job(mc, name, schem, origin.getX(), origin.getY(), origin.getZ(), new ArrayList<>(from)).layoutProblem;
    }

    /** The supply containers the build at {@code origin} can fetch from: at a height it takes, and with a place to stand by them.
     *  One in a chunk not loaded now counts (the build asks again when it starts). In the list's order. */
    public static java.util.Set<BlockPos> feeds(Minecraft mc, String name, Schem schem, BlockPos origin) {
        java.util.Set<BlockPos> out = new java.util.LinkedHashSet<>();
        if (Driver.supplies.isEmpty()) return out;
        boolean fits = new Job(mc, name, schem, origin.getX(), origin.getY(), origin.getZ(), new ArrayList<>()).layoutProblem == null;
        for (BlockPos p : SupplyBook.at(Driver.supplies, origin, schem.sx, schem.sy, schem.sz))
            if (SupplyBook.isOwn(p)) {   // (only one the build really can stand by)
                if (fits && LocalClient.loaded(mc.level, p.getX(), p.getZ()) && !new Job(mc, name, schem, origin.getX(), origin.getY(), origin.getZ(), List.of(p)).containers.isEmpty()) out.add(p);
            } else if (!fits || !LocalClient.loaded(mc.level, p.getX(), p.getZ()) || new Job(mc, name, schem, origin.getX(), origin.getY(), origin.getZ(), List.of(p)).layoutProblem == null) out.add(p);
        return out;
    }

    /** Starts the build now (no dry run); null if it started, else why not. {@code temp}: the temporary blocks it needs. */
    public static String startBuild(Minecraft mc, String name, Schem schem, BlockPos origin, java.util.Set<Integer> keep, int temp, Gaps gaps) {
        if (Driver.job != null) return "a build is running";
        Job job = new Job(mc, name, schem, origin.getX(), origin.getY(), origin.getZ(), new ArrayList<>(feeds(mc, name, schem, origin)), setup(keep, temp));
        if (job.layoutProblem != null) return job.layoutProblem;
        gaps.into(job);
        if (job.plan().unloadedChunks > 0) return "parts of the site are not loaded";
        Driver.preview = null;
        Driver.job = job;
        job.start();
        return null;
    }

    /** Gathered builds use dirt for grass blocks they can't have; -Dmcbc.grassDirt=off: only where the block above turns the grass to dirt anyway. */
    static final boolean DIRT_FOR_GRASS = !"off".equals(System.getProperty("mcbc.grassDirt"));

    /** What else sets up the planner of a gathered build, after {@link #setup}'s own (bot thread, before anything is broken or placed). Empty by default. */
    public static final List<java.util.function.Consumer<mcb.bot.Builder>> BUILDER = new java.util.concurrent.CopyOnWriteArrayList<>();

    /**
     * What a gathered build asks of the builder. The materials gathering could get are carried: scaffolding (it needs string)
     * is not required, there are fewer temporary blocks when the dirt could not be got, and the supply containers are never
     * filled (it uses what was really got). {@code keep}: the player's own items, not the build's: never put in a chest to
     * make room.
     */
    static BuildSetup setup(java.util.Set<Integer> keep, int temp) {
        java.util.Set<Integer> own = java.util.Set.copyOf(keep);
        // (0.9.9: the blocks in the schematic's bounds, except floors, are removed before building)
        // more passes over what the one before left, while each takes some off (seen: the first pass leaves the
        // foot of a pit it never went down into; the second goes down and takes two of three, the third would take the last). Each
        // pass is reached from other stands: leaves a felled tree let go, blocks behind the earlier pass's own work.
        int passes = GatherConfig.maxClearPasses;
        // a gathered build passes only with every cell right (the 3 % per section passed a
        // 64-cell hut with a cell missing); the section count stays the builder judge's for reference
        boolean strict = true;
        return new BuildSetup(temp, false, false, passes, strict, true, DIRT_FOR_GRASS, true, true, b -> {
            b.keep.addAll(own);
            b.grassDirtHere = true;
            b.strictSections = true;   // a gathered build must come out exactly: repair any bad cell
            // a gathered build clears the box once more after the late kinds (survival's MCB_LEFTCLEAR):
            // the clear before the build leaves cells it cannot reach from the ground (seen: dirt and stone at the foot of a
            // pit, "no face in reach, stance not reached"); by the end the bot has stood beside them while building. -Dmcbc.leftClear=off turns it off.
            b.leftClearHere = !"off".equals(System.getProperty("mcbc.leftClear"));
            for (java.util.function.Consumer<mcb.bot.Builder> c : BUILDER) c.accept(b);
        });
    }

    // ------------------------------------------------------------------------------------------------------- the run, seen from outside

    /** A gathering run holds the player (running or paused, not yet building). */
    public static boolean gathering() {
        GatherRun g = GatherRun.current;
        return g != null && (g.state() == GatherRun.State.RUNNING || g.state() == GatherRun.State.PAUSED || g.state() == GatherRun.State.SURVEY);
    }

    /** A gathering run is looking into the base's containers (before its plan is shown). */
    public static boolean surveying() {
        GatherRun g = GatherRun.current;
        return g != null && g.state() == GatherRun.State.SURVEY;
    }

    /** The running build's skip reasons so far (for the run recorder), or null. */
    public static Map<String, Integer> skipReasons() {
        Job j = Driver.job;
        return j == null || j.builder == null ? null : j.builder.skipReasons;
    }

    /** The build goes on although the player is weak and nothing heals it: low health and hunger no longer pause it, until the next rest. */
    public static void resumeWeak(boolean weak) { Job j = Driver.job; if (j != null) j.weakOk = weak; resumeBuild(); }

    /** Goes on with the paused build after the gathering run fetched what it ran out of. */
    public static void resumeBuild() { Job j = Driver.job; if (j != null && j.state == Job.State.PAUSED) j.resume(); }

    /** The running build does without any more of this item. */
    public static void goWithout(Item it) { Job j = Driver.job; if (j != null) j.doWithout.add(mcb.mc.BlockFacts.itemId(it)); }

    /** The player took over while the build was paused. */
    public static void holdBuild(String why) { Job j = Driver.job; if (j != null) j.hold(why); }

    /** Ends a paused build (the shortfall could not be fetched). */
    public static void stopBuild(String why) { Job j = Driver.job; if (j != null && j.state == Job.State.PAUSED) j.stop(why); }

    // ------------------------------------------------------------------------------------------------------- command

    /** The plan shown last (name, build origin, the /mcbc gather arguments) and when: the same call within 60 s starts it. */
    static String pendName, lastArgs;
    static BlockPos pendOrigin;
    static long pendMs;
    /** What the plan shown last can't get. */
    private static Gaps pendGaps = new Gaps();
    private static java.lang.ref.WeakReference<net.minecraft.client.multiplayer.ClientLevel> pendLevel = new java.lang.ref.WeakReference<>(null);

    /** The plan shown last is for this name, less than 60 s old, and for the world the player is in. */
    static boolean recentPlan(Minecraft mc, String name) {
        return name != null && name.equals(pendName) && System.currentTimeMillis() - pendMs < 60_000 && mc.level != null && pendLevel.refersTo(mc.level);
    }

    /** A gather plan for these /mcbc gather arguments (name x y z, the file's origin) is waiting to be confirmed. */
    public static boolean pending(String args) {
        return lastArgs != null && lastArgs.equals(args) && recentPlan(Minecraft.getInstance(), pendName);
    }

    /**
     * /mcbc gather name [x y z]. The first call looks into the base's containers (within baseRadius; it walks there,
     * breaking and placing nothing), then shows the plan: what comes from which container and what is still gathered.
     * The same call within 60 s of the plan starts it.
     */
    /** Without x y z: the nearest clear, level spot to the one ahead of the player (CLEAR_SITE), else the spot ahead. */
    static BlockPos aheadOpen(Minecraft mc, Schem schem) {
        pendAhead = McbcMod.ahead(mc, schem);
        return site(mc, schem, pendAhead, mcb.gather.ChestGuard.NONE);
    }

    /** The spot ahead of the last plan without coordinates (the site is chosen again once the survey knows the chests). */
    private static BlockPos pendAhead;

    private static BlockPos site(Minecraft mc, Schem schem, BlockPos ahead, mcb.gather.ChestGuard keepOff) {
        if (!CLEAR_SITE) return ahead;
        BlockPos open = openSite(mc, schem, ahead, keepOff);
        if (open == null) open = leastBlocks(mc, schem, ahead, keepOff);
        return open != null ? open : ahead;
    }

    /** A box moved away from straight ahead does not go beside a container the survey could not reach. */
    private static boolean nearChest(mcb.gather.ChestGuard g, Schem schem, BlockPos o, BlockPos ahead) {
        return !o.equals(ahead) && g.meets(o.getX() - 1, o.getY() - 1, o.getZ() - 1, o.getX() + schem.sx, o.getY() + schem.sy, o.getZ() + schem.sz);
    }

    static int command(CommandContext<FabricClientCommandSource> c, String name, Schem schem, BlockPos fileOrigin) {
        Minecraft mc = c.getSource().getClient();
        if (Driver.job != null) return McbcMod.fail(c, "a build is running (" + Driver.job.name + "); /mcbc stop first");
        if (GatherRun.current != null || mcbc.gather.NetherRun.running()) return McbcMod.fail(c, "gathering is already running; /mcbc stop first");
        if (mcbc.gather.FarmRun.active()) return McbcMod.fail(c, "a farm harvest is running; /mcbc stop first");
        String other = Hooks.other();
        if (other != null) return McbcMod.fail(c, other);
        schem = schem.keepingHeight();
        boolean recent = recentPlan(mc, name);
        // without x y z the box goes ahead of where the player stood for the plan (the survey walked it elsewhere)
        BlockPos origin = fileOrigin != null ? fileOrigin.offset(schem.offX, schem.offY, schem.offZ) : recent && lastArgs == null ? pendOrigin : aheadOpen(mc, schem);
        String args = fileOrigin == null ? null : name + " " + fileOrigin.getX() + " " + fileOrigin.getY() + " " + fileOrigin.getZ();
        String farm = GatherRun.farmProblem(schem, origin);   // (before the survey walks off; prepare asks again)
        if (farm != null) return McbcMod.fail(c, farm);
        boolean confirm = recent && origin.equals(pendOrigin) && (GatherConfig.baseRadius <= 0 || Storage.last() != null && Storage.last().here() && Storage.last().knowsGiven());
        if (!confirm) {
            pendName = null;
            int radius = GatherConfig.baseRadius;
            if (radius > 0) {
                Storage st = Storage.recent(mc.player.blockPosition(), radius);
                if (st == null) {
                    final Schem sc = schem;
                    String why = GatherRun.survey(mc, name, sc, origin, radius, found -> show(mc, name, sc, origin, args, found));
                    if (why != null) return McbcMod.fail(c, why);
                    McbcMod.say(c, name + ": first it looks in your supply containers within " + radius
                        + " blocks (it walks to each and opens it; it breaks and places nothing; your other containers stay shut). Then the plan comes here.");
                    return 1;
                }
                show(mc, name, schem, origin, args, st);
                return 1;
            }
            show(mc, name, schem, origin, args, null);
            return 1;
        }
        pendName = null;
        GatherRun.Preview p = GatherRun.prepare(mc, name, schem, origin, GatherConfig.baseRadius > 0 ? Storage.last() : null);
        if (p.error() != null) return McbcMod.fail(c, p.error());
        if (!p.run().cannotText().isEmpty()) return McbcMod.fail(c, "can't start: v1 can't get " + p.run().cannotText());
        if (!gapsMode().equals("yes") && !p.run().gaps.within(pendGaps)) {
            McbcMod.say(c, "More of it can't be had than when the plan was shown: here it is again.");
            show(mc, name, schem, origin, args, GatherConfig.baseRadius > 0 ? Storage.last() : null);
            return 1;
        }
        p.run().start(mc);
        return 1;
    }

    private static void say(Minecraft mc, String m) {
        if (mc.player != null) mc.player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[MCB] " + m));
        McbcMod.event(m);
    }

    /** The plan in the chat; the same /mcbc gather within 60 s starts it. */
    static void show(Minecraft mc, String name, Schem schem, BlockPos origin, String args, Storage st) {
        if (mc.player == null) return;
        if (args == null && st != null && pendAhead != null && nearChest(st.chestGuard(), schem, origin, pendAhead)) {
            BlockPos was = origin;
            origin = site(mc, schem, pendAhead, st.chestGuard());
            McbcMod.event("the box moves from " + was.toShortString() + " to " + origin.toShortString() + ": it was beside a container the survey did not reach");
        }
        GatherRun.Preview p = GatherRun.prepare(mc, name, schem, origin, st);
        if (p.error() != null) { say(mc, p.error()); return; }
        pendName = name;
        pendOrigin = origin;
        pendMs = System.currentTimeMillis();
        pendLevel = new java.lang.ref.WeakReference<>(mc.level);
        pendGaps = p.run().gaps;
        lastArgs = args;
        say(mc, name + ": the box goes at " + origin.toShortString() + " (" + schem.sx + " x " + schem.sy + " x " + schem.sz + ").");
        StringBuilder need = new StringBuilder();
        for (var e : p.run().goal().entrySet()) need.append(need.length() == 0 ? "" : ", ").append(e.getValue()).append(' ').append(e.getKey());
        say(mc, "Needs (temporary blocks included): " + need + ".");
        if (p.run().grassText != null) say(mc, p.run().grassText + ".");
        if (SchemFile.line(schem) != null) say(mc, SchemFile.line(schem));
        if (p.run().leftOut != null) say(mc, "Left out of the build: " + p.run().leftOut + "." + (Storage.unreadSupply(st) ? Preview.Plan.UNREAD : ""));
        if (st != null) {
            StringBuilder skip = new StringBuilder();
            for (Storage.Box b : st.skipped()) skip.append(skip.length() == 0 ? "" : "; ").append(b.where().replace('_', ' ')).append(" (").append(b.skipped).append(')');
            say(mc, "Looked in " + st.readCount() + " containers within " + st.radius + " blocks." + (skip.length() == 0 ? "" : " Skipped: " + skip + "."));
            if (st.leftAlone() > 0) say(mc, "Left alone: " + st.leftAlone() + " other containers here. To let it take from one, look at it and run /mcbc supply add (or /mcbc supply here for all within 4 blocks), then plan again.");
            List<String> from = p.run().sourcesText(mc, p.plan());
            say(mc, from.isEmpty() ? "Takes nothing from storage." : "Takes from storage, only this: " + String.join("; ", from) + ".");
            if (p.run().needsTrips(mc, p.plan())) say(mc, "That is more than one load: it puts a chest by the build site, leaves the loads in it and goes back for more.");
        }
        List<String> rest = GatherRun.restText(p.plan());
        if (!rest.isEmpty()) say(mc, "Still to get: " + String.join(", ", rest) + ".");
        else if (p.plan().cannot().isEmpty()) say(mc, "Nothing to gather" + (st == null ? "" : " from the world") + ".");
        if (!p.run().cannotText().isEmpty()) say(mc, "Can't get this yet: " + p.run().cannotText() + ".");
        boolean gaps = !p.run().gaps.items().isEmpty();
        say(mc, "Baritone does the walking and digging. Run the same /mcbc gather again within 60 s "
            + (gaps ? "to build the rest without what is left out (nothing else is put in its place)." : "to start."));
    }
}
