package mcbc.gather;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcb.gather.BaseArea;
import mcb.gather.Cell;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.TrappedChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * What a gathering run knows of the player's storage: the base's containers (found around where /mcbc gather was
 * run, then opened one by one), the supply containers, and the chest it put down at the build site. Contents are what
 * the run saw when it last opened each one; the run keeps them up to date as it takes and leaves things.
 *
 * <p>The base itself is the containers' area plus {@code margin} around it (all heights): nothing there is broken by
 * the run, and nothing placed outside the build box's surroundings ({@link BaseGuard}).</p>
 */
public final class Storage {
    /** One container (a double chest is one, at its first half). */
    public static final class Box {
        final BlockPos pos;
        /** A double chest's other half, else null. */
        final BlockPos other;
        final String kind;
        final Map<Item, Integer> items = new HashMap<>();
        /** A registered supply container the build at this site can use (it fetches the build's own blocks from it). */
        boolean supply;
        /** The bot may take from it : the player named it, or it is a natural chest (dungeon, village ...). The
         *  player's other containers are never opened. */
        boolean given = true;
        /** On the player's supply list. */
        boolean named;
        /** Not the player's: nobody has opened it yet (it still has its loot table). */
        boolean natural;
        /** The chest this run put down at the build site. */
        boolean depot;
        /** A cache bulk gathering filled ({@link Bulk}): never part of the base, and not taken from while {@link Storage#cachesClosed}. */
        boolean cache;
        boolean read;
        /** The bot stood where it could click it (it may still not have opened). */
        boolean reached;
        /** Something built is near it: the player's, or a structure's (see {@link mcb.gather.ChestGuard}). Unknown counts as built. */
        boolean built = true;
        /** When the run last saw or changed {@link #items}. */
        long atMs;
        /** How often the survey ran from lava or fire on the way to it. */
        int fled;
        /** Why it was not looked into (or no longer can be), else null. */
        public String skipped;

        Box(BlockPos pos, BlockPos other, String kind) { this.pos = pos.immutable(); this.other = other == null ? null : other.immutable(); this.kind = kind; }

        /** (nothing to do when it is this box's own map) */
        void set(Map<Item, Integer> now) { if (now != items) { items.clear(); items.putAll(now); } }

        int count(Item i) { return items.getOrDefault(i, 0); }

        boolean usable() { return given && read && skipped == null; }

        public String where() { return kind + " " + pos.getX() + " " + pos.getY() + " " + pos.getZ(); }

        boolean at(BlockPos p) { return pos.equals(p) || p.equals(other); }
    }

    /** The last survey (what /mcbc gather shows and its confirm uses). */
    static Storage last;

    public static Storage last() { return last; }

    final BlockPos center;
    public final int radius;
    final List<Box> boxes = new ArrayList<>();
    final mcb.gather.GameTimers.Survey made = new mcb.gather.GameTimers.Survey(mcbc.GameTime.CLOCK);
    /** The world it was made in (null: not known). */
    private java.lang.ref.WeakReference<Object> world;
    /** Bulk gathering is still gathering: what the caches hold is neither offered to the plan nor taken. */
    boolean cachesClosed;
    /** The base sideways (inclusive); valid when {@link #hasBase}. */
    int x0, z0, x1, z1;
    boolean hasBase;

    Storage(BlockPos center, int radius) { this.center = center.immutable(); this.radius = radius; }

    // ------------------------------------------------------------------------------------------------------ finding

    /** "chest", "trapped_chest", "barrel", "shulker_box", or null for anything else. */
    static String kind(BlockState s) {
        Block b = s.getBlock();
        if (b instanceof TrappedChestBlock) return "trapped_chest";
        if (b instanceof ChestBlock) return "chest";
        if (b instanceof BarrelBlock) return "barrel";
        if (b instanceof ShulkerBoxBlock) return "shulker_box";
        return null;
    }

    /** Every container in loaded chunks within {@code radius} of {@code center} (a double chest once), nearest first. */
    static Storage find(Minecraft mc, BlockPos center, int radius) {
        Storage st = new Storage(center, radius);
        st.world = new java.lang.ref.WeakReference<>(mc.level);
        int r = radius;
        for (int cx = (center.getX() - r) >> 4; cx <= (center.getX() + r) >> 4; cx++) {
            for (int cz = (center.getZ() - r) >> 4; cz <= (center.getZ() + r) >> 4; cz++) {
                if (!mc.level.hasChunk(cx, cz)) continue;
                LevelChunk ch = mc.level.getChunk(cx, cz);
                for (BlockEntity be : ch.getBlockEntities().values()) {
                    BlockPos p = be.getBlockPos();
                    if (Math.abs(p.getX() - center.getX()) > r || Math.abs(p.getZ() - center.getZ()) > r || Math.abs(p.getY() - center.getY()) > r) continue;
                    if (p.distSqr(center) > (double) r * r) continue;
                    BlockState s = mc.level.getBlockState(p);
                    String k = kind(s);
                    if (k == null) continue;
                    BlockPos other = null;
                    if (s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) != ChestType.SINGLE) other = p.relative(ChestBlock.getConnectedDirection(s));
                    if (other != null && st.box(other) != null) continue;
                    Box box = new Box(p, other, k);
                    box.built = looksBuilt(mc, box.pos, box.other);
                    st.boxes.add(box);
                }
            }
        }
        st.boxes.sort(Comparator.comparingDouble(b -> b.pos.distSqr(center)));
        for (Box b : st.boxes) { b.named = named(b); b.given = b.named || takeAll(); }
        st.askNatural(mc);
        return st;
    }

    /** -Dmcbc.takeFrom=all (MCBC_TAKE_FROM): from every container found, else only from those given. */
    static boolean takeAll() { return "all".equalsIgnoreCase(System.getProperty("mcbc.takeFrom", System.getenv().getOrDefault("MCBC_TAKE_FROM", "given"))); }

    private static boolean named(Box b) { return mcbc.McbcBridge.supplies().stream().anyMatch(b::at); }

    /** Which containers nobody has opened yet, as the game's own server knows it (null: asked nobody, or answered and taken in). */
    private java.util.concurrent.CompletableFuture<java.util.Set<BlockPos>> naturalQ;
    private int naturalT;

    private void askNatural(Minecraft mc) {
        var server = mc.getSingleplayerServer();
        if (server == null || mc.level == null) return;
        List<BlockPos> ask = new ArrayList<>();
        for (Box b : boxes) if (!b.named) ask.add(b.pos);   // (with takeFrom=all too: the guard asks which are natural)
        var dim = mc.level.dimension();
        if (!ask.isEmpty()) naturalQ = server.submit(() -> {
            java.util.Set<BlockPos> out = new java.util.HashSet<>();
            var lv = server.getLevel(dim);
            // (a player's own chest has none, nor has a natural one once somebody has looked into it)
            if (lv != null) for (BlockPos p : ask) if (lv.isLoaded(p) && lv.getBlockEntity(p) instanceof net.minecraft.world.RandomizableContainer c && c.getLootTable() != null) out.add(p);
            return out;
        });
    }

    /** The server's answer about natural chests is in (or was not needed, or did not come within 5 s). Once per tick. */
    boolean knowsNatural() {
        if (naturalQ == null) return true;
        if (!naturalQ.isDone() && naturalT++ < 100) return false;
        if (naturalQ.isDone() && !naturalQ.isCompletedExceptionally())
            for (Box b : boxes) if (naturalQ.join().contains(b.pos)) b.given = b.natural = true;
        naturalQ = null;
        return true;
    }

    /** Every named container it found is one it knows as given: false when one was named after the survey (it has not been opened). */
    public boolean knowsGiven() {
        for (Box b : boxes) if (!b.given && named(b)) return false;
        return true;
    }

    /** How many containers it found and leaves alone: the player's own that were not named. */
    public int leftAlone() {
        int n = 0;
        for (Box b : boxes) if (!b.given) n++;
        return n;
    }

    /** The last survey, if it was made near {@code p} with this radius less than 5 minutes (of game time) ago. */
    public static Storage recent(BlockPos p, int radius) {
        Storage s = last;
        if (s == null || !s.here() || !s.made.fresh()) return null;
        int unread = 0;
        for (Box b : s.boxes) if ((b.given || named(b)) && !b.read && b.skipped == null) unread++;   // (stopped half way, or named since: never looked into)
        return mcb.gather.Survey.reusable(s.radius == radius, 0, s.center.distSqr(p), unread) ? s : null;   // (its age: in game time, above)
    }

    /** Whether the player is still in the world (and dimension) it was made in. */
    public boolean here() { return world == null || world.get() == Minecraft.getInstance().level; }

    Box box(BlockPos p) {
        for (Box b : boxes) if (b.at(p)) return b;
        return null;
    }

    /** Why the survey skips a container it cannot reach without digging (GatherRun's survey). */
    static final String NO_WAY = "can't get to it without digging";

    /** What keeps the run off the containers it could not reach: a zone round each with something built by it, and every one itself. */
    public mcb.gather.ChestGuard chestGuard() {
        knowsNatural();   // (takes the answer in if it is there; never waited for here: in step mode the server may be waiting for us)
        List<int[]> zones = new ArrayList<>(), cells = new ArrayList<>();
        for (Box b : boxes) {
            if (b.read || b.reached || b.depot) continue;
            int[] c = {b.pos.getX(), b.pos.getY(), b.pos.getZ()};
            cells.add(c);
            if (b.other != null) cells.add(new int[] {b.other.getX(), b.other.getY(), b.other.getZ()});
            if (b.built && !b.natural) zones.add(c);   // (villages, structures and natural chests may be used; only a player's own are left alone)
        }
        return new mcb.gather.ChestGuard(zones.toArray(int[][]::new), cells.toArray(int[][]::new));
    }

    /** Whether something built is near the container (see {@link mcb.gather.ChestGuard}). */
    private static boolean looksBuilt(Minecraft mc, BlockPos p, BlockPos other) {
        BlockPos q = other == null ? p : other;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        return mcb.gather.ChestGuard.looksBuilt((x, y, z) -> {
            BlockState s = mc.level.getBlockState(m.set(x, y, z));
            return !s.isAir() && s.getFluidState().isEmpty() && !s.canBeReplaced() && !mcbc.GatherBridge.natural(s)
                && !net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath().endsWith("_ore");
        }, p.getX(), p.getY(), p.getZ(), q.getX(), q.getY(), q.getZ());
    }

    /** The base: the containers looked into or stood at (and where the run started), plus {@code margin} around. */
    void setBase(int margin) {
        List<BaseArea.Container> found = new ArrayList<>();
        for (Box b : boxes) found.add(new BaseArea.Container(new Cell(b.pos.getX(), b.pos.getY(), b.pos.getZ()), b.depot || b.cache, (takeAll() || !b.natural) && (!b.given || b.read || b.reached)));   // (stood at but not opened: still the base)
        BaseArea.Region r = BaseArea.of(new Cell(center.getX(), center.getY(), center.getZ()), radius, margin, found);
        hasBase = r.hasBase();
        x0 = r.x0(); x1 = r.x1(); z0 = r.z0(); z1 = r.z1();
        if (r.hasBase()) { yLo = r.yLo(); yHi = r.yHi(); }
    }

    /** The base's height range (its containers' heights, 24 below to 16 above): up in a treetop it is not in the base. */
    int yLo = Integer.MIN_VALUE, yHi = Integer.MAX_VALUE;

    boolean inBase(double x, double z, int pad) {
        return hasBase && x >= x0 - pad && x <= x1 + 1 + pad && z >= z0 - pad && z <= z1 + 1 + pad;
    }

    /** {@link #inBase(double, double, int)} for a player: also within the base's height range. */
    boolean inBase(double x, double y, double z, int pad) {
        return inBase(x, z, pad) && BaseArea.playerInHeights(y, yLo, yHi);
    }

    // ---------------------------------------------------------------------------------------------------- planning

    /** What the supply containers hold, and what all containers hold, by item id (see {@link mcb.gather.StockPlan}). */
    record Held(Map<String, Integer> supplyHas, Map<String, Integer> all) { }

    Held held() {
        Map<String, Integer> supplyHas = new HashMap<>(), all = new HashMap<>();
        for (Box b : boxes) {
            if (!b.usable() || b.cache && cachesClosed) continue;
            for (var e : b.items.entrySet()) {
                String id = GameFacts.id(e.getKey());
                all.merge(id, e.getValue(), Integer::sum);
                if (b.supply) supplyHas.merge(id, e.getValue(), Integer::sum);
            }
        }
        return new Held(supplyHas, all);
    }

    /**
     * Which containers to take {@code want} from: the base's containers first (nearest to {@code from} first), then the
     * supply containers (their part the build does not need). Boxes {@code skip} says no to are left out.
     */
    Map<Box, Map<Item, Integer>> allocate(Map<Item, Integer> want, BlockPos from, java.util.function.Predicate<Box> skip) {
        List<Box> order = new ArrayList<>();
        for (Box b : boxes) if (b.usable() && !(b.cache && cachesClosed) && !skip.test(b)) order.add(b);
        order.sort(Comparator.<Box>comparingInt(b -> b.supply ? 1 : 0).thenComparingDouble(b -> b.pos.distSqr(from)));
        Map<Box, Map<Item, Integer>> out = new LinkedHashMap<>();
        for (var e : want.entrySet()) {
            int left = e.getValue();
            for (Box b : order) {
                if (left <= 0) break;
                int t = Math.min(left, b.count(e.getKey()));
                if (t <= 0) continue;
                out.computeIfAbsent(b, k -> new LinkedHashMap<>()).put(e.getKey(), t);
                left -= t;
            }
        }
        return out;
    }

    /** How many of the item lie in containers the run can take from, the registered supply containers aside. */
    public int countOwn(Item it) {
        int n = 0;
        for (Box b : boxes) if (b.usable() && !b.supply) n += b.count(it);
        return n;
    }

    /** Any of the item in a container the run can take from. */
    public boolean has(Item it) {
        for (Box b : boxes) if (b.usable() && b.count(it) > 0) return true;
        return false;
    }

    /** How many of the item the run can take from containers. */
    public int count(Item it) {
        int n = 0;
        for (Box b : boxes) if (b.usable()) n += b.count(it);
        return n;
    }

    /** A registered supply container that neither the survey {@code st} (may be null) nor this client has looked into. */
    public static boolean unreadSupply(Storage st) {
        for (BlockPos p : mcbc.McbcPort.supplies()) {
            Box b = st == null ? null : st.box(p);
            if ((b == null || !b.read) && mcbc.SupplyStock.seenAt(p) == null) return true;
        }
        return false;
    }

    public List<Box> skipped() {
        List<Box> out = new ArrayList<>();
        for (Box b : boxes) if (b.skipped != null) out.add(b);
        return out;
    }

    public int readCount() {
        int n = 0;
        for (Box b : boxes) if (b.read && !b.depot && !(b.supply && b.pos.distSqr(center) > (double) radius * radius)) n++;
        return n;
    }
}
