package mcbc.gather;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import mcb.gather.AnswerWait;
import mcb.gather.Cell;
import mcb.gather.MenuWork;
import mcb.gather.Plan;
import mcb.gather.Planner;
import mcb.gather.Recipe;
import mcb.gather.SneakWait;
import mcb.gather.Scaffolding;
import mcb.gather.Sources;
import mcb.gather.Step;
import mcb.gather.WalkBack;
import mcb.gather.WalkHome;
import mcb.schem.Schem;
import mcbc.Answers;
import mcbc.GatherBridge;
import mcbc.McbcMod;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Gathers what a schematic needs from an empty (or any) inventory, then builds it: each round it reads the inventory,
 * asks the planner ({@link Planner}) for the next step, and does it - Baritone mines and walks; the crafting table,
 * the 2x2 grid and the furnace are worked by slot clicks, as a player does. When nothing is missing it walks back to
 * where it started and starts the build (as /mcbc build, without the dry run). Client thread only; one at a time.
 *
 * <p>With the base's storage ({@link Storage}): before the plan is shown it walks to every container of the base and
 * opens it (a survey run, which ends by showing the plan). The run then takes from storage first, only what the plan
 * uses, and carries it to the build site; what doesn't fit in one load goes into a chest it puts down at the site
 * (a supply container the build fetches from), in as many trips as it takes. In the base it breaks nothing and
 * Baritone places nothing ({@link BaseGuard}), and gathering from the world starts outside the base.
 *
 * <p>Pauses (and gives the player back) on any movement, jump, sneak or click key, or a screen the player opens
 * (Esc's menu, the inventory); /mcbc resume or K carries on. Any failure ends the run with a plain reason.
 */
public final class GatherRun {
    public enum State { SURVEY, RUNNING, PAUSED, BUILDING, DONE }

    public static GatherRun current, last;

    final String name;
    final Schem schem;
    final BlockPos origin;
    BlockPos home;
    /** Home was checked against the world as standable at the box floor's level (see {@link #standHome}). */
    final Set<BlockPos> badHomes = new HashSet<>();
    int pillarSlack, raiseShort, slackAdded; boolean noRaise;
    /** What the ways home use up, gathered on top (own walker, raised home). */
    final mcb.gather.WalkSlack walkSlack = new mcb.gather.WalkSlack();
    /** Home before it was raised: home again when the pillar is given up. */
    BlockPos lowHome;
    /** Where this run's entries in {@link BaseGuard#placed()} start. */
    private final int placedFrom = BaseGuard.placed().size();
    final List<String> pillarKinds = new ArrayList<>();
    boolean homeChecked, raise, raiseSlack;   // raise: home is a cell in the air or dug out (see raiseHome)
    final Map<String, Integer> goal;
    /** What the build leaves out, for the player; null when nothing. */
    public String leftOut;
    /** What the player carried at the start that the build does not use: the builder never puts it in a chest. */
    final java.util.Set<Integer> personal = new java.util.HashSet<>();
    final Map<String, String> cannot;
    final GameFacts facts;
    /** The base's storage and the supply containers; null when the base is not used (baseRadius 0). */
    final Storage storage;
    State state = State.RUNNING;
    String phase = "planning", pauseReason, endText;
    boolean pass;
    long startMs, buildStartMs, endMs;
    /** The same moments in game time (GameTime): the reports give both. */
    long startGame, buildStartGame, endGame;
    int rounds, steps, emptyCrafts;
    final List<String> log = new ArrayList<>();
    private GatherBaritone.Saved saved;
    /** The base guard of a paused run, which is down while the player has the controls. */
    private BaseGuard pausedGuard;
    /** Blocks Baritone does not break during a run: the stations and chests it puts down. */
    private static final List<Block> KEEP = List.of(Blocks.CRAFTING_TABLE, Blocks.FURNACE, Blocks.CHEST);
    private final Set<KeyMapping> heldAtStart = new HashSet<>();
    private Action action;
    /** Cells where a station would not go down (blocked for a reason it can't see). */
    final Set<BlockPos> badSpots = new HashSet<>();
    private int sameFailures;
    private String lastFailure;
    /** While set, the run first gets these (the chests for the build site) and puts them down there. */
    private Map<String, Integer> depotGoal;
    private boolean noDepot, hauled, wentToSite;
    /** Items taken out of storage and items left in the site's chest, for the report. */
    final Map<String, Integer> taken = new LinkedHashMap<>(), left = new LinkedHashMap<>();
    int trips, escapes;
    /** The temporary blocks the builder asks for before it starts: fewer only after dirt could not be got. */
    private int tempLeast = mcb.gather.DirtShort.COUNT;
    /** Containers clicked and given up that may still open. */
    private int lateMenus;
    /** What a load for the site's chest took and has not left there yet: kept when the load is interrupted (a pause, lava). */
    final Map<Item, Integer> load = new LinkedHashMap<>();
    /** For a survey run: what to do with the plan once every container has been looked into. */
    private Runnable afterSurvey;

    GatherRun(String name, Schem schem, BlockPos origin, BlockPos home, Map<String, Integer> goal, Map<String, String> cannot, GameFacts facts, Storage storage) {
        this.name = name; this.schem = schem; this.origin = origin; this.home = home; this.goal = goal; this.cannot = cannot; this.facts = facts; this.storage = storage;
    }

    // ------------------------------------------------------------------------------------------------ the dry run / start

    /** What a run for this schematic would do: the plan's first round, and what can't be got. */
    public record Preview(GatherRun run, Plan plan, String error) { }

    /** Why gathering can't run here, or null. */
    static String unable(Minecraft mc) {
        if (!mcbc.Baritones.present()) return "gathering needs Baritone (it does the walking and digging); it isn't installed";
        if (mc.player.isCreative() || mc.player.isSpectator()) return "switch to survival first";
        return null;
    }

    /**
     * Builds a run (not started) for the schematic at the given build origin (the /mcbc build origin), using
     * {@code storage} (a finished survey; null = only what is carried and the supply containers' build blocks).
     */
    public static Preview prepare(Minecraft mc, String name, Schem schem, BlockPos origin, Storage storage) {
        String u = unable(mc);
        if (u != null) return new Preview(null, null, u);
        String[] why = new String[1];
        GameFacts facts = GameFacts.read(mc, why);
        if (facts == null) return new Preview(null, null, why[0]);
        String refused = GatherBridge.layoutProblem(mc, name, schem, origin);
        if (refused != null) return new Preview(null, null, refused);
        Map<String, Integer> goal = new LinkedHashMap<>();
        if (storage != null) addSupplies(mc, storage);   // (first: what is off the list by now is not there for the goal either)
        GatherBridge.Goal wanted = GatherBridge.goal(mc, schem, origin, storage == null, storage);
        for (var e : wanted.items().entrySet()) goal.merge(GameFacts.id(e.getKey()), e.getValue(), Integer::sum);
        GatherRun run = new GatherRun(name, schem, origin, standable(mc.level, homeFor(mc.player.blockPosition(), schem, origin), schem, origin), goal, new LinkedHashMap<>(), facts, storage);
        run.leftOut = wanted.leftOut();
        Plan plan = run.plan(mc);
        run.cannot.putAll(plan.cannot());
        return new Preview(run, plan, null);
    }

    private static final String NOT_YET = "a supply container not looked into yet";

    /** The registered supply containers the survey did not open: their contents as far as this client knows them. */
    static void addSupplies(Minecraft mc, Storage st) {
        List<BlockPos> listed = mcbc.McbcPort.supplies();
        // (a survey is used again for 5 minutes) what is off the supply list by now covers nothing of the goal
        for (Storage.Box b : st.boxes) if (b.supply && listed.stream().noneMatch(b::at)) b.supply = b.depot = false;
        st.boxes.removeIf(b -> !b.supply && b.pos.distSqr(st.center) > (double) st.radius * st.radius);
        for (BlockPos p : listed) {
            Storage.Box b = st.box(p);
            mcbc.SupplyStock.Seen last = mcbc.SupplyStock.lastSeen(p);
            Map<Item, Integer> seen = last == null ? null : last.plain();
            if (b != null) {
                b.supply = true;
                if (b.read && last != null && last.atMs() > b.atMs) { b.set(seen); b.atMs = last.atMs(); }   // (opened again since, by the player or the builder)
                // (added here when the plan was shown, not known then: the client may have seen into it since. One the survey gave up on stays out)
                else if (!b.read && last != null && NOT_YET.equals(b.skipped)) { b.set(seen); b.read = true; b.skipped = null; b.atMs = last.atMs(); }
                continue;
            }
            String kind = Storage.kind(mc.level.getBlockState(p));
            if (kind == null) continue;
            b = new Storage.Box(p, mcbc.McbcPort.otherHalf(p), kind);
            b.supply = true;
            if (seen != null) { b.items.putAll(seen); b.read = true; }
            else b.skipped = NOT_YET;
            st.boxes.add(b);
        }
    }

    /**
     * The survey (the first /mcbc gather with the base on): walks to every container within {@code radius} and opens
     * it, breaking and placing nothing, then calls {@code then} with the storage it found. Null if it started, else why not.
     */
    public static String survey(Minecraft mc, String name, Schem schem, BlockPos origin, int radius, java.util.function.Consumer<Storage> then) {
        String u = unable(mc);
        if (u != null) return u;
        Storage st = Storage.find(mc, mc.player.blockPosition(), radius);
        GatherRun run = new GatherRun(name, schem, origin, mc.player.blockPosition(), Map.of(), new LinkedHashMap<>(), null, st);
        run.state = State.SURVEY;
        run.afterSurvey = () -> then.accept(st);
        run.startMs = System.currentTimeMillis();
        run.startGame = mcbc.GameTime.ms();
        run.saved = GatherBaritone.Saved.apply(List.of());
        GatherBaritone.rules(false, false);
        BaseGuard.set(new BaseGuard(0, 0, -1, -1, true, null, null));
        run.rememberHeldKeys(mc);
        run.action = run.new SurveyAction();
        current = run;
        Storage.last = st;
        run.note("survey: " + st.boxes.size() + " containers within " + radius);
        return null;
    }

    /** Where to stand to start the build: where the player stood, if beside the box; else just outside the box on the
     *  player's side (the builder plans from where it stands, within a few blocks of the box). */
    static BlockPos homeFor(BlockPos p, Schem schem, BlockPos o) {
        int x0 = o.getX() - 2, x1 = o.getX() + schem.sx + 1, z0 = o.getZ() - 2, z1 = o.getZ() + schem.sz + 1;
        if (p.getX() >= x0 - 2 && p.getX() <= x1 + 2 && p.getZ() >= z0 - 2 && p.getZ() <= z1 + 2 && Math.abs(p.getY() - o.getY()) <= 2) return p;
        int cx = Math.max(x0, Math.min(x1, p.getX())), cz = Math.max(z0, Math.min(z1, p.getZ()));
        return new BlockPos(cx, o.getY(), cz);
    }

    /** Where to stand to start the build, read from the world as it is when the bot heads
     *  back: a cell beside the box (1 or 2 out, footprint excluded) with room for the body and a sturdy floor, its feet on
     *  the box floor's level (else one up), nearest to the old {@link #homeFor} spot. {@link #homeFor} alone put home
     *  at the floor's level whatever stood there: on a box beside a hill that cell is inside the hill, Baritone dug a
     *  pocket into it to get there, and the build started with the bot shut in that pocket, its feet a layer below the
     *  box floor (the bottom of the builder's world), and the builder - which breaks nothing outside the box - placed
     *  only what it could reach from there ("no way to place" for the rest; 0 placed when nothing was in reach).
     *  A cell off mud and away from water goes first, also 3 out ({@link WalkBack#besideBox}).
     *  Null when no cell within 2 qualifies (a box hanging in the air all round): the caller keeps the old home. */
    static BlockPos standHome(net.minecraft.world.level.Level lv, BlockPos old, Schem schem, BlockPos o) { return standHome(lv, old, schem, o, Set.of()); }

    static BlockPos standHome(net.minecraft.world.level.Level lv, BlockPos old, Schem schem, BlockPos o, Set<BlockPos> skip) {
        Cell c = WalkBack.besideBox(new mcbc.LevelGround(lv), cell(old), cell(o), schem.sx, schem.sz, f -> skip.contains(pos(f)));
        return c == null ? null : pos(c);
    }

    private static Cell cell(BlockPos p) { return new Cell(p.getX(), p.getY(), p.getZ()); }

    private static BlockPos pos(Cell c) { return new BlockPos(c.x(), c.y(), c.z()); }

    /** Outside the box, at most 3 out from it, on its floor's level or one up. */
    private boolean besideBox(BlockPos f) {
        int out = Math.max(Math.max(origin.getX() - f.getX(), f.getX() - (origin.getX() + schem.sx - 1)), Math.max(origin.getZ() - f.getZ(), f.getZ() - (origin.getZ() + schem.sz - 1)));
        return out >= 1 && out <= 3 && f.getY() >= origin.getY() && f.getY() <= origin.getY() + 1;
    }

    /** Blocks a pillar needs to stand at {@code f}: the empty cells under it down to the first solid one (at most 64). */
    static int pillarHeight(net.minecraft.world.level.Level lv, BlockPos f) {
        int n = 0;
        for (BlockPos c = f.below(); n < 64 && c.getY() > lv.getMinY(); c = c.below()) {
            BlockState s = lv.getBlockState(c);
            if (!s.getCollisionShape(lv, c).isEmpty() || !s.getFluidState().isEmpty()) break;
            n++;
        }
        return n;
    }

    /**
     * (a box hanging in the air) When no cell beside the box can be stood on at the floor's level:
     * the nearest ring cell at that level whose body and floor cells hold no fluid and can be dug (Baritone digs the
     * room, puts a block under it or pillars up to it). Null when there is none either.
     */
    static BlockPos raiseHome(net.minecraft.world.level.Level lv, BlockPos old, Schem schem, BlockPos o) {
        BlockPos best = null; double bestD = Double.MAX_VALUE;
        for (int x = o.getX() - 2; x <= o.getX() + schem.sx + 1; x++) for (int z = o.getZ() - 2; z <= o.getZ() + schem.sz + 1; z++) {
            if (x >= o.getX() && x < o.getX() + schem.sx && z >= o.getZ() && z < o.getZ() + schem.sz) continue;
            BlockPos f = new BlockPos(x, o.getY(), z);
            boolean ok = !lv.getBlockState(f.below()).is(Blocks.MUD);   // (Baritone does not stand on mud)
            for (BlockPos c : new BlockPos[] {f, f.above(), f.below()}) {
                BlockState s = lv.getBlockState(c);
                if (!s.getFluidState().isEmpty() || s.getDestroySpeed(lv, c) < 0) { ok = false; break; }
            }
            if (!ok) continue;
            double d = f.distSqr(old);
            if (d < bestD) { bestD = d; best = f; }
        }
        return best;
    }

    /** Feet and head cells without a collision box or fluid, and a sturdy top under the feet. */
    static boolean standable(net.minecraft.world.level.Level lv, BlockPos f) {
        return WalkBack.roomAndFloor(new mcbc.LevelGround(lv), cell(f)) && !lv.getBlockState(f.below()).is(Blocks.MUD);   // (Baritone does not walk on mud: see GatherBridge.R)
    }

    /** The walk-back cell chosen before the run: {@link WalkBack#cell}, from the level. */
    static BlockPos standable(net.minecraft.world.level.Level level, BlockPos home, Schem schem, BlockPos o) {
        if (level == null) return home;
        return pos(WalkBack.cell(new mcbc.LevelGround(level), cell(home), cell(o), schem.sx, schem.sz));
    }

    public void start(Minecraft mc) {
        GatherMine.context(schem, origin);
        current = this;
        OwnWalk.resetPlaced();
        OwnWalk.resetFlee();
        OwnWalk.footingFloors = Map.of();
        startMs = System.currentTimeMillis();
        startGame = mcbc.GameTime.ms();
        mcbc.ClientRate.runStarts();
        mcbc.record.Recorder.gatherStart(mc, name, new int[] {origin.getX(), origin.getY(), origin.getZ()}, new int[] {schem.sx, schem.sy, schem.sz}, goal);
        saved = GatherBaritone.Saved.apply(KEEP);
        guardUp();
        rememberHeldKeys(mc);
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && !goal.containsKey(GameFacts.id(s.getItem()))) personal.add(net.minecraft.world.item.Item.getId(s.getItem()));
        }
        say("gathering for " + name + ": " + goalText() + (cannot.isEmpty() ? "" : "; can't get yet: " + cannotText())
            + ". Press any movement key or Esc to pause; /mcbc stop ends it.");
    }

    /** The base guard for the run: nothing broken in the base, nothing placed there but beside the build box. */
    private void guardUp() {
        if (storage == null) return;
        storage.setBase(mcbc.GatherConfig.baseMargin);
        if (!storage.hasBase) return;
        BlockPos a = origin.offset(-3, -4, -3), b = origin.offset(schem.sx + 2, schem.sy + 3, schem.sz + 2);
        BaseGuard g = new BaseGuard(storage.x0, storage.z0, storage.x1, storage.z1, false, a, b);
        g.yLo = storage.yLo; g.yHi = storage.yHi;
        BaseGuard.set(g);
    }

    /** The margin reaches 4 below the box floor; a climbing walk back may place this much further down (12 below in all). */
    private static final int CLIMB_DEPTH = 8;

    /** Sideways within the margin round the build box where the base guard lets blocks be placed ({@link #guardUp}). */
    private boolean inMargin(BlockPos p) {
        BaseGuard g = BaseGuard.active();
        return g != null && g.placeMin != null && p.getX() >= g.placeMin.getX() && p.getX() <= g.placeMax.getX()
            && p.getZ() >= g.placeMin.getZ() && p.getZ() <= g.placeMax.getZ();
    }

    String goalText() {
        StringBuilder sb = new StringBuilder();
        for (var e : goal.entrySet()) sb.append(sb.length() == 0 ? "" : ", ").append(e.getValue()).append(' ').append(e.getKey());
        return sb.toString();
    }

    public String cannotText() {
        StringBuilder sb = new StringBuilder();
        for (var e : cannot.entrySet()) sb.append(sb.length() == 0 ? "" : "; ").append(goal.getOrDefault(e.getKey(), 0)).append(' ').append(e.getKey()).append(" (").append(e.getValue()).append(')');
        return sb.toString();
    }

    Plan plan(Minecraft mc) {
        Map<String, Integer> have = carried(mc.player);
        Set<String> near = new HashSet<>();
        if (findStation(mc, Blocks.CRAFTING_TABLE, STATION_R) != null) near.add(Planner.TABLE);
        if (findStation(mc, Blocks.FURNACE, STATION_R) != null) near.add(Planner.FURNACE);
        Set<String> seen = seen(mc);
        Storage.Held h = storage == null ? null : storage.held();
        return mcb.gather.StockPlan.plan(facts.planner, depotGoal, () -> withTemp(mc, have, seen), have, h == null ? null : h.supplyHas(), h == null ? null : h.all(), near, seen);
    }

    mcb.gather.TempBlocks temp;

    /** The goal with its temporary blocks of the kind that is cheapest now ({@link mcb.gather.TempBlocks#goal}). */
    Map<String, Integer> withTemp(Minecraft mc, Map<String, Integer> have, Set<String> seen) {
        if (temp == null) temp = new mcb.gather.TempBlocks(GatherBridge.tempKinds(schem), this::note);
        return temp.goal(goal, have, seen, mc.player.getBlockY() < 56 && !mc.level.canSeeSky(mc.player.blockPosition().above()));
    }

    // ---- for the preview (GatherBridge)

    /** Per container, what the plan's takes would come from (nearest to the player first). */
    public List<String> sourcesText(Minecraft mc, Plan plan) {
        List<String> out = new ArrayList<>();
        if (storage == null || plan.take().isEmpty()) return out;
        Map<Item, Integer> want = items(plan.take());
        for (var e : storage.allocate(want, mc.player.blockPosition(), b -> false).entrySet()) {
            StringBuilder sb = new StringBuilder();
            for (var i : e.getValue().entrySet()) sb.append(sb.length() == 0 ? "" : ", ").append(i.getValue()).append(' ').append(GameFacts.id(i.getKey()));
            out.add(sb + " from the " + e.getKey().where().replace('_', ' ') + (e.getKey().supply ? " (supply)" : ""));
        }
        return out;
    }

    /** What the plan still makes or gathers after the takes, summed per item: "gather 32 dirt", "craft 1 oak_door". */
    public static List<String> restText(Plan plan) {
        Map<String, Integer> gather = new LinkedHashMap<>(), make = new LinkedHashMap<>();
        List<Step> rest = plan.afterTakes();
        // (the first craft already holds every later craft of its recipe)
        Recipe folded = !rest.isEmpty() && rest.get(0) instanceof Step.Craft c0 ? c0.recipe() : null;
        for (int i = 0; i < rest.size(); i++) {
            Step s = rest.get(i);
            if (s instanceof Step.Gather g) gather.merge(g.label(), g.count(), Integer::sum);
            else if (s instanceof Step.Craft c) { if (i == 0 || !c.recipe().equals(folded)) make.merge(c.recipe().output(), c.times() * c.recipe().count(), Integer::sum); }
            else if (s instanceof Step.Smelt sm) make.merge(sm.recipe().output(), sm.times(), Integer::sum);
        }
        List<String> out = new ArrayList<>();
        for (var e : gather.entrySet()) out.add("gather " + e.getValue() + " " + e.getKey());
        for (var e : make.entrySet()) out.add("make " + e.getValue() + " " + e.getKey());
        return out;
    }

    /** Whether the plan's takes need more than one load (a chest at the build site and several trips). */
    public boolean needsTrips(Minecraft mc, Plan plan) {
        return storage != null && !plan.take().isEmpty() && !fits(mc.player, items(plan.take()));
    }

    public Storage storage() { return storage; }

    static Map<Item, Integer> items(Map<String, Integer> ids) {
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (var e : ids.entrySet()) { Item i = GameFacts.item(e.getKey()); if (i != Items.AIR) out.merge(i, e.getValue(), Integer::sum); }
        return out;
    }

    /** Whether {@code want} fits in the inventory with 3 slots to spare (for what gathering picks up). */
    static boolean fits(LocalPlayer p, Map<Item, Integer> want) {
        return slotsFor(p, want) <= Chests.freeSlots(p) - 3;
    }

    /** New inventory slots {@code want} takes (after topping up the stacks already carried). */
    static int slotsFor(LocalPlayer p, Map<Item, Integer> want) {
        int slots = 0;
        for (var e : want.entrySet()) {
            int max = e.getKey().getDefaultMaxStackSize(), rest = Math.max(0, e.getValue() - topUp(p, e.getKey()));
            slots += (rest + max - 1) / max;
        }
        return slots;
    }

    /** How many of the item go on the stacks of it already carried. */
    static int topUp(LocalPlayer p, Item item) {
        int top = 0;
        Inventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) { ItemStack s = inv.getItem(i); if (s.is(item)) top += Math.max(0, s.getMaxStackSize() - s.getCount()); }
        return top;
    }

    static Map<String, Integer> carried(LocalPlayer p) {
        Map<String, Integer> out = new HashMap<>();
        Inventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty()) out.merge(GameFacts.id(s.getItem()), s.getCount(), Integer::sum);
        }
        return out;
    }

    static int count(LocalPlayer p, Item item) {
        int n = 0;
        Inventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) { ItemStack s = inv.getItem(i); if (s.is(item)) n += s.getCount(); }
        return n;
    }

    /** Natural blocks within 32 blocks, outside the base (the planner prefers them). */
    Set<String> seen(Minecraft mc) {
        Set<String> wanted = new HashSet<>();
        for (Sources.Natural n : Sources.NATURAL) wanted.add(n.block());
        Set<String> out = new HashSet<>();
        BlockPos p = mc.player.blockPosition();
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        Map<Block, String> ids = new HashMap<>();
        for (String w : wanted) { Block b = GameFacts.block(w); if (b != null) ids.put(b, w); }
        for (int dy = -16; dy <= 24; dy += 1) for (int dx = -32; dx <= 32; dx += 2) for (int dz = -32; dz <= 32; dz += 2) {
            q.set(p.getX() + dx, p.getY() + dy, p.getZ() + dz);
            if (storage != null && storage.inBase(q.getX(), q.getZ(), 0)) continue;
            String id = ids.get(mc.level.getBlockState(q).getBlock());
            if (id != null) out.add(id);
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------------- the loop

    /** Every client tick (Driver.preTick). */
    public static void tick(Minecraft mc) {
        GatherRun r = current;
        if (r == null) return;
        try {
            r.tickRun(mc);
        } catch (RuntimeException e) {
            McbcMod.LOG.error("[mcbc] gather", e);
            r.fail(mc, "internal error: " + e);
        }
    }

    /** A switch of gathering that is on unless set to `off`; MCB_STOCK turns it off with all other defaults. */
    private static boolean onUnlessOff(String name) {
        String set = System.getenv(name);
        return set == null ? System.getenv("MCB_STOCK") == null : !"off".equals(set);
    }
    private static final boolean STRIP_TRAP = mcb.bot.Sw.env("MCB_STRIPTRAP") != null, DIRT_ONCE = onUnlessOff("MCB_DIRTONCE"),
        SUPPLY_AGAIN = onUnlessOff("MCB_SUPPLYAGAIN"), CHEST_ONCE = mcb.bot.Sw.env("MCB_CHESTONCE") != null;
    private BlockPos stillAt;
    private int stillFor;
    private boolean stripFree;
    /** A pit in the 2 blocks beside the base: with neither breaking nor placing there is no way out of it. On the way out of the base or home, the
     *  bot having stood still there for 5 s: both are allowed until it is out of the strip. (The base itself stays guarded. Not after a time alone:
     *  a walk that merely takes long would dig its way back into the base.) */
    private boolean stuckInStrip(Minecraft mc) {
        if (!action.wayOut()) { stillAt = null; return stripFree = false; }
        BlockPos p = mc.player.blockPosition();
        if (stillAt == null || p.distManhattan(stillAt) > 1) { stillAt = p.immutable(); stillFor = 0; } else stillFor++;
        if (storage.inBase(mc.player.getX(), mc.player.getY(), mc.player.getZ(), 0)) return stripFree = false;
        return stripFree |= stillFor >= 100;
    }

    /** While the walk back climbs, blocks may go down further below the box than otherwise. */
    private void climbGuard() {
        BaseGuard guard = BaseGuard.active();
        if (guard != null) guard.climbDepth = action != null && action.placeInBase() ? CLIMB_DEPTH : 0;
    }

    private void tickRun(Minecraft mc) {
        climbGuard();   // (first: the walker plans its climb with it)
        GatherWalk.tick(mc);   // (own walker, -Dmcbc.ownWalk=on)
        if (state == State.DONE) { current = null; return; }
        if (mc.player == null || mc.level == null) { fail(mc, "left the world"); return; }
        if (state == State.BUILDING) {
            String js = mcbc.McbcPort.jobState();
            if ((js.equals("NONE") || js.equals("DONE")) && !gatherAgain(mc)) finish(mc);
            return;
        }
        if (state == State.PAUSED) return;
        if (mc.player.isDeadOrDying()) { fail(mc, "the player died"); return; }
        String owner = ownerInput(mc);
        if (owner != null) {
            if (state == State.SURVEY) { fail(mc, owner); return; }
            pause(mc, owner);
            return;
        }
        if (hazardTick(mc)) return;
        if (surface(mc)) return;
        if (action == null && state == State.SURVEY) action = new SurveyAction();   // (after walking away from lava or fire)
        if (action == null) {
            // a container that opened late: with it open nothing gets onto the hotbar ("no crafting_table carried")
            // (the round starts a tick later: a close and the next clicks in one tick is nothing a player does)
            if (mc.player.containerMenu != mc.player.inventoryMenu) { if (lateMenus > 0 && Chests.isBoxMenu(mc.player.containerMenu)) lateMenus--; mc.player.closeContainer(); return; }
            rounds++;
            Plan plan = plan(mc);
            scaffoldRule(mc, plan);
            if (plan.done()) {
                if (depotGoal != null) {
                    if (!plan.cannot().isEmpty()) { note("no chest for the build site (" + plan.cannot() + "); carrying loads instead"); depotGoal = null; noDepot = true; return; }
                    action = new PlaceDepot();
                } else {
                    cannot.putAll(lost(plan));   // (storage had it when the plan was shown, and has not now)
                    if (!mcb.gather.Arrival.hasAll(plan, cannot)) { fail(mc, "has everything it can get, but can't get " + cannotText()); return; }
                    action = new GoHome();
                }
            } else {
                Step s = plan.first();
                steps++;
                note("round " + rounds + ": " + s + (s instanceof Step.Take ? " (takes " + plan.take() + ")" : ""));
                if (rounds == 1) note("  plan: " + plan.steps());
                if (s instanceof Step.Take) action = haul(mc, plan);
                else if (hauled && !wentToSite && mc.player.blockPosition().distSqr(home) > 40 * 40) action = new WalkToSite();
                else if (s instanceof Step.Gather g) action = new GatherAction(g);
                else if (s instanceof Step.Craft c) action = new CraftAction(c);
                else if (s instanceof Step.Smelt sm) action = new SmeltAction(sm);
            }
            if (action == null) return;
            phase = action.toString();
        }
        // what Baritone may do here: nothing broken or placed in the base; nothing placed while carrying from storage
        boolean inBase = storage != null && storage.inBase(mc.player.getX(), mc.player.getY(), mc.player.getZ(), 2);
        climbGuard();
        boolean strip = STRIP_TRAP && inBase && stuckInStrip(mc);
        if (!inBase) { stripFree = false; stillAt = null; }
        GatherBaritone.rules(action.breakOk() && (!inBase || strip || action.breakInBase()),
            action.placeOk() && (!inBase || strip || (action.placeInBase() && inMargin(mc.player.blockPosition()))));
        scaffoldTick(mc);
        String r = action.tick(mc);
        if (r == null) return;
        Action done = action;
        action = null;
        done.letGo(mc);
        if (done instanceof SurveyAction) { surveyed(mc); return; }
        if (r.equals(OK)) { sameFailures = 0; return; }
        if (done instanceof GoHome) {
            if (r.equals(BUILD)) return;
            fail(mc, r);
            return;
        }
        // a step that failed: plan again (the inventory may have moved on); the same failure thrice ends the run
        note("  failed: " + r);
        // (seen in a swamp: the grass is under water, Baritone does not mine it, by hand a few dirt in minutes, then
        // "Baritone found no grass_block to mine" thrice) a dirt round that fails: the temporary blocks are cobblestone
        // from now on (withTemp keeps it so); the next round plans for that instead
        if (done instanceof GatherAction ga && "dirt".equals(ga.g.item()) && temp != null && temp.dirtFailed()) {
            walkSlack.move("dirt", "cobblestone");
            note("  temporary blocks: cobblestone (the dirt round failed)");
            sameFailures = 0; lastFailure = null;
            return;
        }
        if (done instanceof HaulAction h && h.learnt) { sameFailures = 0; lastFailure = null; return; }   // (each container is found out once)
        if (r.equals(lastFailure)) sameFailures++;
        else { sameFailures = 1; lastFailure = r; }
        if (!DIRT_ONCE && sameFailures < 3) return;
        // (a build that uses cobblestone, so it can't stand in) it goes on with the dirt it has, see DirtShort
        // (what was added for the way home is not the build's: with it kept back, 4 blocks used on the way up ended the run)
        int raised = done instanceof GatherAction ga && "dirt".equals(ga.g.item()) && goal.containsKey("dirt") ? walkSlack.raised("dirt") : 0;
        var after = mcb.gather.DirtShort.failedRound(done instanceof GatherAction ga ? ga.g.item() : null, temp == null ? null : temp.kinds, temp != null && temp.switched() ? "cobblestone" : null,
            sameFailures, goal.getOrDefault("dirt", 0) - raised, carried(mc.player).getOrDefault("dirt", 0), tempLeast);
        // before the third failure only the build with less dirt acts: every other answer (a build that itself uses dirt gets COBBLESTONE, which
        // nothing here carries out) waits for it, or the first failed search for dirt ends the run
        if (mcb.gather.DirtShort.waits(after, sameFailures)) return;
        if (after.what() != mcb.gather.DirtShort.What.FEWER) { fail(mc, r); return; }
        walkSlack.giveUp("dirt");
        goal.put("dirt", after.dirtGoal());
        tempLeast = after.temp();
        note("  temporary blocks: " + after.temp() + " dirt instead of " + mcb.gather.DirtShort.COUNT + " (no more dirt to be had)");
        sameFailures = 0; lastFailure = null;
    }

    private int surfaceT;

    /** Under water with the air running out (Baritone can stand still there, failing to find a path): swim up first.
     *  True while it does. */
    private boolean surface(Minecraft mc) {
        LocalPlayer p = mc.player;
        boolean under = p.isUnderWater();
        if (surfaceT == 0 && !(under && p.getAirSupply() < 150)) return false;
        if (surfaceT == 0) {
            note("  under water with little air: swimming up");
            try { GatherWalk.cancel(); } catch (RuntimeException | LinkageError e) { /* nothing */ }
        }
        surfaceT++;
        // up until the head is out and a moment more (or give up after 15 s). Under a ceiling (one run sank under
        // a sand bank it had mined and drowned pressing jump against it for 270 s): swim sideways to the nearest column
        // with water all the way up to air.
        if (under) {
            mc.options.keyJump.setDown(true);
            BlockPos head = BlockPos.containing(p.getX(), p.getEyeY(), p.getZ());
            if (surfaceT > 10 && !open(mc, head.above())) {
                if (openCol == null || surfaceT % 100 == 0) {
                    BlockPos c = openColumn(mc, head);
                    if (c != null && !c.equals(openCol)) note("  under a ceiling: swimming to open water at " + c.getX() + " " + c.getZ());
                    openCol = c;
                }
                if (openCol != null) {
                    p.setYRot((float) (Mth.atan2(openCol.getZ() + 0.5 - p.getZ(), openCol.getX() + 0.5 - p.getX()) * Mth.RAD_TO_DEG) - 90f);
                    mc.options.keyUp.setDown(true);
                }
            } else mc.options.keyUp.setDown(false);
            if (surfaceT > 20 * 15) { stopSurfacing(mc); return false; }
            return true;
        }
        mc.options.keyUp.setDown(false);
        if (surfaceT < 10000) surfaceT = 10000;
        if (++surfaceT < 10000 + 30) { mc.options.keyJump.setDown(true); return true; }
        stopSurfacing(mc);
        return false;
    }

    private BlockPos openCol;

    private void stopSurfacing(Minecraft mc) {
        mc.options.keyJump.setDown(false); mc.options.keyUp.setDown(false);
        surfaceT = 0; openCol = null;
    }

    /** Nothing to collide with (water, air, seagrass...). */
    private static boolean open(Minecraft mc, BlockPos pos) {
        return mc.level.getBlockState(pos).getCollisionShape(mc.level, pos).isEmpty();
    }

    /** The nearest column within 6 blocks, reachable in a straight line at head height, that is open from the head
     *  up to air (no water) within 12 blocks; null if none. */
    static BlockPos openColumn(Minecraft mc, BlockPos head) {
        BlockPos best = null; double bestD = Double.MAX_VALUE;
        for (int dx = -6; dx <= 6; dx++)
            for (int dz = -6; dz <= 6; dz++) {
                double d = dx * dx + dz * dz;
                if (d == 0 || d > 36 || d >= bestD) continue;
                BlockPos c = head.offset(dx, 0, dz);
                if (!open(mc, c) || !open(mc, c.below())) continue;
                boolean line = true;
                for (int i = 1; i < 8 && line; i++) {
                    BlockPos s = BlockPos.containing(head.getX() + 0.5 + dx * i / 8.0, head.getY() + 0.5, head.getZ() + 0.5 + dz * i / 8.0);
                    line = open(mc, s) && open(mc, s.below());
                }
                if (!line) continue;
                boolean up = false;
                for (int y = 1; y <= 12; y++) {
                    BlockPos u = c.above(y);
                    if (!open(mc, u)) break;
                    if (mc.level.getFluidState(u).isEmpty()) { up = true; break; }
                }
                if (up) { best = c; bestD = d; }
            }
        return best;
    }

    // ---- lava and fire: the builder's Safety.check stops the build near them, but gathering had nothing (seen:
    // the bot dug down a shaft with its bare hands, lava came down the shaft, and it died in 4 s)

    private int hazardN, fleeT, hazardCool;
    private final mcb.gather.GameTimers.Flee flee = new mcb.gather.GameTimers.Flee(mcbc.GameTime.CLOCK);

    /** The nearest lava or fire cell that can reach the player: within 1 sideways, 1 below to 3 above (lava runs down). */
    private static BlockPos hazardNear(Minecraft mc) {
        BlockPos c = mc.player.blockPosition();
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        BlockPos best = null;
        double bd = 1e9;
        for (int dy = -1; dy <= 3; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            BlockState st = mc.level.getBlockState(q.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz));
            if (st.getFluidState().is(net.minecraft.tags.FluidTags.LAVA) || st.getBlock() instanceof net.minecraft.world.level.block.BaseFireBlock) {
                double d = dx * dx + dy * dy + dz * dz;
                if (d < bd) { bd = d; best = q.immutable(); }
            }
        }
        return best;
    }

    /** Runs from lava or fire next to the player; true while it does (the step waits). Six times in 10 min (game time): stops the run alive. */
    private boolean hazardTick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (fleeT > 0) {
            fleeT--;
            if (fleeT == 0 || (fleeT < 190 && !GatherWalk.walking())) { fleeT = 0; hazardCool = 40; GatherWalk.cancel(); return false; }
            return true;
        }
        if (hazardCool > 0) { hazardCool--; return false; }
        if (++hazardN % 4 != 0) return false;
        BlockPos hz = hazardNear(mc);
        if (hz == null && !p.isInLava() && !p.isOnFire()) return false;
        int fled = flee.again();
        if (fled > 6) { fail(mc, "lava or fire next to the bot six times in 10 minutes: stopping before it dies"); return true; }
        if (hz == null) hz = p.blockPosition();
        note("  lava or fire at " + hz.toShortString() + (p.isInLava() ? " (in it)" : p.isOnFire() ? " (on fire)" : "") + ": walking away from it (" + fled + ")");
        if (action instanceof SurveyAction sv && sv.v != null && ++sv.v.box.fled >= 2) sv.v.box.skipped = "lava or fire on the way to it";
        if (action != null) action.stop(mc);   // (the keys it holds, its dig target, its open menu)
        GatherWalk.cancel();
        // the step is planned again afterwards; the survey has no plan: it goes on with the containers not looked into yet
        action = state == State.SURVEY ? new SurveyAction() : null;
        GatherWalk.runAwayFrom(hz, 10);
        fleeT = 200;
        phase = "walking away from lava";
        return true;
    }

    /** Blocks Baritone may use as scaffolding, if the run does not need them. */
    static final List<String> THROW = mcb.gather.Arrival.THROW;
    /** Which of them are on Baritone's list, and when it is set again. */
    private final Scaffolding scaffold = new Scaffolding();

    /**
     * Baritone's scaffolding (its "throwaway items", dirt/cobblestone/netherrack/stone by default) limited to what the
     * run doesn't need: it put smelted stone and gathered dirt down as pillars and bridges, and the run gathered and
     * smelted them again (a run in the badlands made its 2 stone three times). Kinds in the goal or used by a planned step
     * stay off the list unless carried well beyond the goal.
     */
    void scaffoldRule(Minecraft mc, Plan plan) {
        Map<String, Integer> have = carried(mc.player);
        Map<String, Integer> g = withTemp(mc, have, Set.of("grass_block"));
        Set<String> used = new HashSet<>();
        for (Step s : plan.steps()) {
            if (s instanceof Step.Gather ga) used.addAll(ga.anyOf());
            else if (s instanceof Step.Craft c) for (var slot : c.recipe().slots()) used.addAll(slot);
            else if (s instanceof Step.Smelt sm) { for (var slot : sm.recipe().slots()) used.addAll(slot); used.add(sm.fuel()); }
        }
        scaffold.round(have, g, used);
        // (own walker) the same for its pillars and bridges, as an order and not a ban. All gathered: this is the way home, which the slack is for
        OwnWalk.footingFloors = mcb.gather.Footing.floors(g, plan.steps(), plan.done() ? walkSlack::added : k -> 0);
        scaffoldTick(mc);
    }

    /**
     * Baritone's list is by type: once a kind is on it, Baritone places it for the whole round (a cobblestone round can
     * last 10 minutes), so a goal kind allowed at goal+9 went down to 1 (seen: 32 dirt in the goal, carried 1-36 while
     * Baritone placed it). Checked every 10 ticks: a kind leaves the list as soon as it is down to its goal count.
     */
    void scaffoldTick(Minecraft mc) {
        List<String> kinds = scaffold.due(() -> carried(mc.player));
        if (kinds == null) return;
        try { GatherBaritone.throwaway(blockItems(kinds)); } catch (RuntimeException | LinkageError e) { return; }
        note("  scaffolding allowed: " + (kinds.isEmpty() ? "none" : String.join(" ", kinds)));
        scaffold.given(kinds);
    }

    private static List<Item> blockItems(List<String> kinds) {
        List<Item> out = new ArrayList<>();
        for (String k : kinds) out.add(GameFacts.item(k));
        return out;
    }

    /** The next take from storage: into the inventory, or (more than one load) to the chest at the build site. */
    private Action haul(Minecraft mc, Plan plan) {
        Map<Item, Integer> want = items(plan.take());
        List<Storage.Box> depots = new ArrayList<>();
        for (Storage.Box b : storage.boxes) if (b.depot && b.usable()) depots.add(b);
        if (!depots.isEmpty()) {
            // what the site's chest already holds for a craft (beyond the build's own part of it) is not fetched again
            Map<Item, Integer> all = want;
            want = new LinkedHashMap<>();
            for (var e : all.entrySet()) {
                int held = 0, build = goal.getOrDefault(GameFacts.id(e.getKey()), 0);
                for (Storage.Box b : storage.boxes) if (b.supply && b.usable()) { if (b.depot) held += b.count(e.getKey()); else build -= b.count(e.getKey()); }
                int n = e.getValue() - Math.max(0, held - Math.max(0, build));
                if (n > 0) want.put(e.getKey(), n);
            }
            // everything away from the site goes to its chest first; then what the steps need comes out of it
            Map<Item, Integer> far = total(storage.allocate(want, mc.player.blockPosition(), b -> b.depot || nearSite(b.pos)));
            if (!far.isEmpty()) return new HaulAction(far, depots, b -> b.depot || nearSite(b.pos));
            // more than one load in a base chest near the site: the builder does not fetch from that one, so it goes to the site's chest too
            Map<Item, Integer> near = fits(mc.player, want) ? Map.of() : total(storage.allocate(want, mc.player.blockPosition(), b -> b.supply));
            if (!near.isEmpty()) return new HaulAction(near, depots, b -> b.supply);
            // into the inventory: the site's chest gives only what it holds for this, the rest comes from where it lies
            HaulAction take = new HaulAction(all, null);
            take.alloc = storage.allocate(want, mc.player.blockPosition(), b -> b.depot);
            Map<Item, Integer> rest = new LinkedHashMap<>(all);
            for (var e : total(take.alloc).entrySet()) rest.merge(e.getKey(), -e.getValue(), Integer::sum);
            take.alloc.putAll(storage.allocate(rest, mc.player.blockPosition(), b -> !b.depot));
            return take;
        }
        if (depotGoal == null && !noDepot && !fits(mc.player, want)) {
            int stacks = 0;
            for (var e : want.entrySet()) stacks += (e.getValue() + e.getKey().getDefaultMaxStackSize() - 1) / e.getKey().getDefaultMaxStackSize();
            int chests = Math.max(1, Math.min(4, (stacks + 26) / 27));
            depotGoal = new LinkedHashMap<>(Map.of("chest", chests));
            note("more than one load (" + stacks + " stacks): first " + chests + " chest(s) for the build site");
            return null;
        }
        return new HaulAction(want, null);
    }

    private static Map<Item, Integer> total(Map<Storage.Box, Map<Item, Integer>> alloc) {
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (var e : alloc.values()) for (var i : e.entrySet()) out.merge(i.getKey(), i.getValue(), Integer::sum);
        return out;
    }

    boolean nearSite(BlockPos p) {
        return p.distSqr(home) <= 16 * 16;
    }

    /** What the plan can't get, less what a supply container the run could no longer open still holds (the builder fetches from those). */
    private Map<String, String> lost(Plan plan) {
        Map<String, String> out = new LinkedHashMap<>(plan.cannot());
        if (storage != null) out.keySet().removeIf(k -> {
            int n = 0;
            for (Storage.Box b : storage.boxes) if (b.supply && b.read && b.skipped != null) n += b.count(GameFacts.item(k));
            return n > 0 && n >= plan.missing().getOrDefault(k, Integer.MAX_VALUE);
        });
        return out;
    }

    static final String OK = "ok", BUILD = "build", NO_HAND = "no free hand to open it with";
    /** A station this near (blocks, sideways) is walked back to rather than made again. */
    static final int STATION_R = 24;
    /**
     * Ticks to wait for a table or furnace to open. Given up after 40 it was clicked again, and with an answer slower than
     * that the first screen came while the server was at the second: it dropped the clicks in the first, the second showed
     * an empty furnace, the step was "ok" with nothing smelted, and the next one the same, without end.
     */
    static final int OPEN_WAIT = 120;

    void note(String m) {
        String line = String.format(Locale.ROOT, "%5.0fs %s", (System.currentTimeMillis() - startMs) / 1000.0, m);
        log.add(line);
        McbcMod.event("gather: " + line);
    }

    private void say(String m) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal("[MCB] " + m));
        McbcMod.event(m);
    }

    /** The blocks the run put down inside the base and that are still there, so that the player can find them. */
    private void listPlaced(Minecraft mc) {
        if (mc.level == null) return;
        Set<BlockPos> left = new LinkedHashSet<>(BaseGuard.placed().subList(placedFrom, BaseGuard.placed().size()));
        left.removeIf(q -> mc.level.getBlockState(q).canBeReplaced());
        if (left.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (BlockPos q : left) sb.append("; ").append(q.toShortString()).append(' ').append(mc.level.getBlockState(q).getBlock().getName().getString());
        note("  " + left.size() + " blocks the run put down in the base are still there: " + sb.substring(2));
    }

    void fail(Minecraft mc, String why) {
        listPlaced(mc);
        release(mc);
        boolean survey = state == State.SURVEY;
        endText = (survey ? "looking in the containers stopped: " : "gathering for " + name + " stopped: ") + why;
        endMs = System.currentTimeMillis();
        endGame = mcbc.GameTime.ms();
        note("FAIL " + why);
        mcbc.ClientRate.log("end");
        say(endText);
        state = State.DONE;
        last = this;
        current = null;
    }

    private void surveyed(Minecraft mc) {
        release(mc);
        endMs = System.currentTimeMillis();
        endGame = mcbc.GameTime.ms();
        endText = "surveyed " + storage.readCount() + " containers in " + secs(endMs - startMs) + (storage.skipped().isEmpty() ? "" : "; skipped " + storage.skipped().size());
        note(endText);
        state = State.DONE;
        last = this;
        current = null;
        if (afterSurvey != null) afterSurvey.run();
    }

    private BaseGuard buildGuard;
    private boolean gatheredAgain;
    /** The build did not even start, for want of what a registered supply container was to give: the builder does not get to it (it has rules of its
     *  own for where it stands). One this run has stood at is a container like any other from now on: it carries what the build wants to the site
     *  itself. One it has never stood at (its contents are known from the mod's own server) does not count any more. Once a run. */
    private boolean gatherAgain(Minecraft mc) {
        String end = mcbc.McbcPort.lastEndText();
        if (!SUPPLY_AGAIN || gatheredAgain || storage == null || end == null || !end.contains("not started: short of")) return false;
        List<String> out = new ArrayList<>();
        for (Storage.Box b : storage.boxes) if (b.supply && b.usable()) {
            if (b.reached) b.supply = false; else b.skipped = "the build could not get to it";
            out.add(b.where());
        }
        if (out.isEmpty()) return false;
        gatheredAgain = true;
        note("the build could not start; the run gets itself what " + String.join(", ", out) + " was to give");
        rememberHeldKeys(mc);
        saved = GatherBaritone.Saved.apply(KEEP);
        scaffold.forget();
        BaseGuard.set(buildGuard);
        state = State.RUNNING;
        return true;
    }

    private void finish(Minecraft mc) {
        String verdict = mcbc.McbcPort.lastEndText();
        pass = verdict != null && verdict.contains(" - PASS");
        endText = name + ": gathered in " + secs(buildStartMs - startMs) + ", built in " + secs(System.currentTimeMillis() - buildStartMs) + ". " + (verdict == null ? "" : verdict);
        endMs = System.currentTimeMillis();
        endGame = mcbc.GameTime.ms();
        note("END " + endText);
        mcbc.ClientRate.log("end");
        state = State.DONE;
        last = this;
        current = null;
    }

    static String secs(long ms) { return String.format(Locale.ROOT, "%.0f s", ms / 1000.0); }

    private void release(Minecraft mc) {
        // (with the world gone a step's stop can fail; the rest still has to be given back)
        try { if (action != null) action.stop(mc); } catch (RuntimeException | LinkageError e) { McbcMod.LOG.warn("[mcbc] gather: stopping " + action, e); }
        action = null;
        if (surfaceT != 0) stopSurfacing(mc);
        BaseGuard.clear();
        try { GatherWalk.cancel(); } catch (RuntimeException | LinkageError e) { /* nothing */ }
        if (saved != null) { saved.restore(); saved = null; }
        if (mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
    }

    public void pause(Minecraft mc, String why) {
        if (state != State.RUNNING) return;
        if (action != null) action.stop(mc);
        action = null;
        if (surfaceT != 0) stopSurfacing(mc);
        try { GatherWalk.cancel(); } catch (RuntimeException | LinkageError e) { /* nothing */ }
        // the player's hands are the player's: their own breaks in the base, their own Baritone settings (allowInventory alone
        // has Baritone sort the hotbar on every tick)
        pausedGuard = BaseGuard.active();
        if (pausedGuard != null) pausedGuard.climbDepth = 0;
        BaseGuard.clear();
        if (saved != null) { saved.restore(); saved = null; }
        state = State.PAUSED;
        pauseReason = why;
        note("paused: " + why);
        say("gathering paused (" + why + "). /mcbc resume or K carries on; /mcbc stop ends it.");
    }

    public void resume(Minecraft mc) {
        if (state != State.PAUSED) return;
        rememberHeldKeys(mc);
        saved = GatherBaritone.Saved.apply(KEEP);
        scaffold.forget();   // (the player's scaffolding list is back: the next round sets the run's again)
        BaseGuard.set(pausedGuard);
        state = State.RUNNING;
        note("resumed");
        say("gathering resumed");
    }

    public void stop(Minecraft mc, String why) {
        if (state == State.BUILDING) { state = State.DONE; current = null; last = this; return; }
        fail(mc, why);
    }

    // ---- the player takes over
    private KeyMapping[] controls(Minecraft mc) {
        var o = mc.options;
        return new KeyMapping[] {o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keyShift, o.keyAttack, o.keyUse, o.keyInventory};
    }

    private void rememberHeldKeys(Minecraft mc) {
        heldAtStart.clear();
        for (KeyMapping k : controls(mc)) if (mcbc.Keys.isPressed(k)) heldAtStart.add(k);
    }

    private String ownerInput(Minecraft mc) {
        var screen = mc.gui.screen();
        if (screen != null && !(screen instanceof AbstractContainerScreen) && !(screen instanceof ChatScreen)
            && !screen.getClass().getName().startsWith("mcbc.")) return "a screen was opened (" + screen.getClass().getSimpleName() + ")";
        // in Tactical View's watch mode the keys move the camera; with a screen open they type
        boolean elsewhere = mcbc.TacticalWatch.pose() != null || screen != null;
        for (KeyMapping k : controls(mc)) {
            boolean down = mcbc.Keys.isPressed(k);
            if (!down) heldAtStart.remove(k);
            else if (elsewhere) heldAtStart.add(k);
            else if (!heldAtStart.contains(k)) return "you pressed " + k.getName().replace("key.", "");
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------- for the tests

    /** For the run recorder: state, phase, rounds (tab-separated) of the current or last run, or null. */
    public static String recState() {
        GatherRun r = current != null ? current : last;
        return r == null ? null : r.state.name() + "\t" + r.phase + "\t" + r.rounds;
    }

    public static Map<String, Object> describe() {
        GatherRun r = current != null ? current : last;
        Map<String, Object> m = new LinkedHashMap<>();
        if (r == null) { m.put("state", "NONE"); return m; }
        m.put("name", r.name);
        m.put("state", r.state.name());
        m.put("survey", r.afterSurvey != null);
        m.put("phase", r.phase);
        m.put("pauseReason", r.pauseReason);
        m.put("endText", r.endText);
        m.put("pass", r.pass);
        m.put("rounds", r.rounds);
        m.put("gatherMs", (r.buildStartMs > 0 ? r.buildStartMs : System.currentTimeMillis()) - r.startMs);
        m.put("totalMs", (r.endMs > 0 ? r.endMs : System.currentTimeMillis()) - r.startMs);
        m.put("gatherGameMs", (r.buildStartMs > 0 ? r.buildStartGame : mcbc.GameTime.ms()) - r.startGame);
        m.put("totalGameMs", (r.endMs > 0 ? r.endGame : mcbc.GameTime.ms()) - r.startGame);
        if (mcbc.ClientRate.STEP) m.put("stepHold", mcbc.StepHold.describe());
        m.put("cannot", r.cannot);
        m.put("goal", r.goal);
        m.put("taken", r.taken);
        m.put("leftAtSite", r.left);
        m.put("trips", r.trips);
        m.put("escapes", r.escapes);
        m.put("guardRefused", BaseGuard.refused());
        if (r.storage != null) {
            List<Map<String, Object>> boxes = new ArrayList<>();
            for (Storage.Box b : r.storage.boxes) {
                Map<String, Object> bm = new LinkedHashMap<>();
                bm.put("where", b.where());
                bm.put("read", b.read);
                bm.put("supply", b.supply);
                bm.put("depot", b.depot);
                bm.put("skipped", b.skipped);
                Map<String, Integer> items = new java.util.TreeMap<>();
                for (var e : b.items.entrySet()) items.put(GameFacts.id(e.getKey()), e.getValue());
                bm.put("items", items);
                boxes.add(bm);
            }
            m.put("boxes", boxes);
            if (r.storage.hasBase) m.put("base", List.of(r.storage.x0, r.storage.z0, r.storage.x1, r.storage.z1));
        }
        m.put("log", r.log.size() > 80 ? r.log.subList(r.log.size() - 80, r.log.size()) : r.log);
        return m;
    }

    public State state() { return state; }

    public Map<String, Integer> goal() { return goal; }

    // ---------------------------------------------------------------------------------------------------------- actions

    /** One step being done; tick returns null while busy, {@link #OK} when done, else why it failed. */
    private abstract static class Action {
        int t;
        abstract String tick(Minecraft mc);
        void stop(Minecraft mc) { }
        /** Releases keys and a break the action holds itself; also when it ends by its own result (no stop then). */
        void letGo(Minecraft mc) { }
        /** Whether Baritone may break blocks for this action (never in the base). */
        boolean breakOk() { return true; }
        /** Whether Baritone may place blocks for this action (never in the base). */
        boolean placeOk() { return true; }
        /** Baritone's mining gives up when it may not break, so it keeps that in the base; the base guard and the
         *  mine blacklist keep it off the base's blocks. */
        boolean breakInBase() { return false; }
        /** Whether this walks out of the base or home (see stuckInStrip). */
        boolean wayOut() { return false; }
        /** Whether Baritone may place temporary blocks while beside the build box even though that is in the base. */
        boolean placeInBase() { return false; }
    }

    // ---- storage

    /** Walks to a container (placing nothing, and in the base breaking nothing) and opens it with an empty hand. */
    private final class Visit {
        final Storage.Box box;
        String sub = "walk";
        int t, walkT, tries, openT, sneakT, menuId = -1;

        Visit(Storage.Box box) { this.box = box; }

        /** Where it stood when it last asked for a way. */
        BlockPos asked;

        /** Null while busy; {@link #OK} once its menu is open and filled; else why not. */
        String tick(Minecraft mc) {
            LocalPlayer p = mc.player;
            // a container that opened after it was given up: not this one
            if (!sub.equals("open") && p.containerMenu != p.inventoryMenu && Chests.isBoxMenu(p.containerMenu)) { p.closeContainer(); if (lateMenus > 0) lateMenus--; return null; }
            switch (sub) {
                case "walk" -> {
                    if (p.onGround() && Chests.clickable(mc, box.pos, box.other) != null) { GatherWalk.cancel(); box.reached = true; sub = "hand"; t = 0; return null; }
                    if (walkT == 0 || (!GatherWalk.walking() && walkT % 40 == 0)) {
                        // (from the same cell the search that has just ended without a way ends so again, and each one looks at all the land there is:
                        // a buried temple chest took 5 of them, 240 to 440 ticks)
                        if (tries++ >= 4 || CHEST_ONCE && p.blockPosition().equals(asked)) return Storage.NO_WAY;
                        asked = p.blockPosition();
                        GatherWalk.getTo(box.pos);
                    }
                    if (++walkT > 20 * 90) return "can't get to it (walked 90 s)";
                    return null;
                }
                case "hand" -> {
                    if (!Chests.safeHand(mc)) return NO_HAND;
                    if (++t < 3) return null;   // (the hotbar change reaches the server first)
                    BlockHitResult hit = Chests.clickable(mc, box.pos, box.other);
                    if (hit == null) { sub = "walk"; walkT = 1; return null; }
                    if (SneakWait.more(sneakT, p.isSecondaryUseActive())) { if (SneakWait.last(++sneakT)) Chests.emptyHand(mc); return null; }
                    if (!(mc.level.getBlockState(box.pos).getBlock() instanceof ChestBlock) && Storage.kind(mc.level.getBlockState(box.pos)) == null) return "it is gone";
                    menuId = p.containerMenu.containerId;
                    Chests.use(mc, hit);
                    sub = "open";
                    t = 0;
                    return null;
                }
                case "open" -> {
                    AbstractContainerMenu m = p.containerMenu;
                    if (m != p.inventoryMenu && m.containerId != menuId && Chests.isBoxMenu(m) && lateMenus > 0) {
                        // it may be the one given up before, only now open: closed, and this one clicked again
                        lateMenus--;
                        p.closeContainer();
                        sub = "hand";
                        t = openT = 0;
                        return null;
                    }
                    if (m != p.inventoryMenu && m.containerId != menuId && Chests.isBoxMenu(m) && Answers.filled(m)) return ++openT >= 4 ? OK : null;
                    if (++t > 100) lateMenus++;
                    if (t > 100) return "it does not open" + (box.kind.endsWith("chest") ? " (a block on top of it?)" : "");
                    return null;
                }
                default -> { return null; }
            }
        }
    }

    /** Opens every container of the base in turn and notes what each holds. */
    private final class SurveyAction extends Action {
        Visit v;

        @Override String tick(Minecraft mc) {
            LocalPlayer p = mc.player;
            if (v == null) {
                Storage.Box next = null;
                double bd = Double.MAX_VALUE;
                for (Storage.Box b : storage.boxes) {
                    if (b.read || b.skipped != null) continue;
                    double d = b.pos.distSqr(p.blockPosition());
                    if (d < bd) { bd = d; next = b; }
                }
                if (next == null) return OK;
                v = new Visit(next);
                phase = "looking in the " + next.where();
            }
            String r = v.tick(mc);
            if (r == null) return null;
            if (r.equals(OK)) {
                v.box.items.clear();
                v.box.items.putAll(Chests.contents(p.containerMenu));
                v.box.read = true;
                v.box.atMs = System.currentTimeMillis();
                note("  " + v.box.where() + ": " + Chests.contents(p.containerMenu).size() + " kinds");
            } else {
                v.box.skipped = r;
                note("  skipped " + v.box.where() + ": " + r);
            }
            if (p.containerMenu != p.inventoryMenu) p.closeContainer();
            GatherWalk.cancel();
            v = null;
            return null;
        }

        @Override void stop(Minecraft mc) {
            GatherWalk.cancel();
            if (mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
        }

        @Override boolean breakOk() { return false; }

        @Override boolean placeOk() { return false; }

        @Override public String toString() { return "looking in the containers"; }
    }

    /**
     * Takes {@code want} out of storage, exactly, nearest container first, as much as fits. With {@code depots}: one
     * load, then carried to the chests at the build site and left there (only what this trip took).
     */
    private final class HaulAction extends Action {
        final Map<Item, Integer> want;
        final List<Storage.Box> depots;
        Map<Storage.Box, Map<Item, Integer>> alloc;
        final Map<Item, Integer> trip;
        Visit v;
        String sub = "load";
        int moved, put, depotIx, depositT;
        /** A container was not as the plan had it (unreachable, emptied): the next plan differs. */
        boolean learnt;

        /** Slots this load leaves empty (-1: not decided yet). */
        int keep = -1;
        /** The containers it does not take from. */
        final java.util.function.Predicate<Storage.Box> not;

        HaulAction(Map<Item, Integer> want, List<Storage.Box> depots) { this(want, depots, b -> depots != null && (b.depot || nearSite(b.pos))); }

        HaulAction(Map<Item, Integer> want, List<Storage.Box> depots, java.util.function.Predicate<Storage.Box> not) {
            this.not = not;
            this.want = new LinkedHashMap<>(want);
            this.depots = depots;
            this.trip = depots != null ? load : new LinkedHashMap<>();
        }

        @Override String tick(Minecraft mc) {
            LocalPlayer p = mc.player;
            if (alloc == null) {
                alloc = storage.allocate(want, p.blockPosition(), not);
                if (alloc.isEmpty()) return "storage no longer has what the plan takes";
            }
            switch (sub) {
                case "load" -> {
                    if (v == null) {
                        Storage.Box next = null;
                        double bd = Double.MAX_VALUE;
                        for (Storage.Box b : alloc.keySet()) { double d = b.pos.distSqr(p.blockPosition()); if (d < bd) { bd = d; next = b; } }
                        if (next == null) { sub = depots != null && !trip.isEmpty() ? "deposit" : "done"; return null; }
                        v = new Visit(next);
                        phase = "taking from the " + next.where();
                    }
                    String r = v.tick(mc);
                    if (r == null) return null;
                    Storage.Box b = v.box;
                    Map<Item, Integer> mine = alloc.remove(b);
                    v = null;
                    if (!r.equals(OK)) {
                        b.skipped = r;
                        learnt = true;
                        note("  skipped " + b.where() + ": " + r);
                        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
                        return null;
                    }
                    AbstractContainerMenu m = p.containerMenu;
                    int n = Chests.boxSlots(m);
                    Map<Item, Integer> was = new HashMap<>(b.items);
                    b.items.clear();
                    b.items.putAll(Chests.contents(m));
                    for (Item i : mine.keySet()) if (b.count(i) < was.getOrDefault(i, 0)) learnt = true;
                    // (a load for the site's chests may leave a slot empty: with a block in the hand it is "no free hand to open it with"; one
                    // carried over from an interrupted trip has to be left there first)
                    if (keep < 0) keep = mcb.gather.HaulLoad.keep(depots != null, Chests.toolOnHotbar(p), Chests.freeSlots(p), mine.keySet().stream().mapToInt(i -> topUp(p, i)).sum() + (depots != null && !trip.isEmpty() ? 1 : 0));
                    boolean full = mcb.gather.HaulLoad.take(mine, b::count, item -> mcb.gather.HaulLoad.room(topUp(p, item), Chests.freeSlots(p), item.getDefaultMaxStackSize(), keep), (item, k) -> Chests.move(mc, m, 0, n, n, m.slots.size(), item, k), (item, got) -> {
                        trip.merge(item, got, Integer::sum);
                        taken.merge(GameFacts.id(item), got, Integer::sum);
                        want.merge(item, -got, Integer::sum);
                        moved += got;
                    });
                    b.items.clear();
                    b.items.putAll(Chests.contents(m));
                    b.atMs = System.currentTimeMillis();
                    note("  took " + trip + " so far, from " + b.where());
                    p.closeContainer();
                    GatherWalk.cancel();
                    hauled = true;
                    if (mcb.gather.HaulLoad.over(full, Chests.freeSlots(p), keep)) sub = depots != null && !trip.isEmpty() ? "deposit" : "done";
                    return null;
                }
                case "deposit" -> {
                    depositT++;
                    if (depotIx >= depots.size()) { note("  the site's chests are full; keeping " + trip); sub = "done"; return null; }
                    Storage.Box d = depots.get(depotIx);
                    if (v == null) { v = new Visit(d); phase = "taking it to the chest at the build site"; }
                    String r = v.tick(mc);
                    if (r == null) return null;
                    v = null;
                    if (!r.equals(OK)) {
                        note("  the site's " + d.where() + ": " + r);
                        if (!r.equals(NO_HAND)) d.skipped = r;   // (nothing wrong with the chest)
                        depotIx++;
                        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
                        return null;
                    }
                    AbstractContainerMenu m = p.containerMenu;
                    int n = Chests.boxSlots(m);
                    for (var e : new ArrayList<>(trip.entrySet())) {
                        int k = Math.min(e.getValue(), Chests.count(m, n, m.slots.size(), e.getKey()));
                        int put = k <= 0 ? 0 : Chests.move(mc, m, n, m.slots.size(), 0, n, e.getKey(), k);
                        this.put += put;
                        if (put > 0) left.merge(GameFacts.id(e.getKey()), put, Integer::sum);
                        int rest = e.getValue() - put;
                        if (rest <= 0 || k < e.getValue() && put == k) trip.remove(e.getKey());
                        else trip.put(e.getKey(), rest);
                    }
                    d.items.clear();
                    d.items.putAll(Chests.contents(m));
                    d.atMs = System.currentTimeMillis();
                    p.closeContainer();
                    GatherWalk.cancel();
                    note("  left at the site: " + d.where() + " now holds " + d.items.size() + " kinds");
                    if (!trip.isEmpty()) depotIx++;
                    else { sub = "done"; trips++; }
                    return null;
                }
                default -> {
                    return moved > 0 || put > 0 ? OK : "could not take anything out of storage";
                }
            }
        }

        @Override void stop(Minecraft mc) {
            GatherWalk.cancel();
            if (mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
        }

        /** Nothing placed while carrying (the load is often the build's own blocks), unless the way to the site's
         *  chest needs it after 45 s. */
        @Override boolean placeOk() { return sub.equals("deposit") && depositT > 20 * 45; }

        @Override public String toString() { return depots != null ? "carrying a load to the build site" : "taking from storage"; }
    }

    /** Walks to the build site and puts down the chest(s) to leave the loads in; they become supply containers. */
    private final class PlaceDepot extends Action {
        String sub = "walk";
        int walkT, holdWait, placeT, placed, need;
        BlockPos spot;

        @Override String tick(Minecraft mc) {
            LocalPlayer p = mc.player;
            if (need == 0) need = Math.max(1, depotGoal == null ? 1 : depotGoal.getOrDefault("chest", 1));
            switch (sub) {
                case "walk" -> {
                    if (p.blockPosition().distSqr(home) <= 9) { GatherWalk.cancel(); sub = "place"; return null; }
                    if (walkT++ == 0 || (!GatherWalk.walking() && walkT % 40 == 0)) GatherWalk.walkNear(home, 2);
                    if (walkT > 20 * 240) return "could not walk to the build site";
                    return null;
                }
                case "place" -> {
                    if (placed >= need) { depotGoal = null; return OK; }
                    spot = placeSpot(mc, true);
                    if (spot == null) {
                        if (placed > 0) { depotGoal = null; return OK; }
                        return "no room for a chest by the build site";
                    }
                    if (!hold(mc, s -> s.is(Items.CHEST))) { if (placed > 0) { depotGoal = null; return OK; } return "no chest carried"; }
                    if (holdWait++ < 2) return null;
                    holdWait = 0;
                    useOn(mc, spot.below(), Direction.UP);
                    sub = "placed";
                    placeT = 0;
                    return null;
                }
                case "placed" -> {
                    var down = AnswerWait.placed(++placeT, mc.level.getBlockState(spot).getBlock() instanceof ChestBlock, Answers.settled(mc), Answers.LATE);
                    if (down == AnswerWait.Placed.YES) {
                        Storage.Box b = new Storage.Box(spot, null, "chest");
                        b.depot = true;
                        b.supply = true;
                        b.read = true;
                        storage.boxes.add(b);
                        if (!mcbc.Driver.supplies.contains(spot)) mcbc.Driver.supplies.add(spot.immutable());
                        placed++;
                        note("  a chest for the loads at " + spot.toShortString() + " (a supply container now)");
                        sub = "place";
                        return null;
                    }
                    if (down == AnswerWait.Placed.NO) {
                        badSpots.add(spot);
                        sub = "place";
                        if (badSpots.size() >= 6) return "could not put a chest down at the build site";
                    }
                    return null;
                }
                default -> { return OK; }
            }
        }

        @Override void stop(Minecraft mc) { GatherWalk.cancel(); }

        @Override boolean placeOk() { return walkT > 20 * 45; }

        @Override public String toString() { return "putting a chest at the build site"; }
    }

    /** After taking from storage: to the build site before anything else (gathering then starts there). */
    private final class WalkToSite extends Action {
        @Override String tick(Minecraft mc) {
            double d = Math.sqrt(mc.player.blockPosition().distSqr(home));
            if (d <= 4) { GatherWalk.cancel(); wentToSite = true; return OK; }
            if (t++ == 0 || (!GatherWalk.walking() && t % 40 == 0)) GatherWalk.walkNear(home, 3);
            if (t > 20 * 240) { wentToSite = true; GatherWalk.cancel(); return OK; }
            return null;
        }

        @Override void stop(Minecraft mc) { GatherWalk.cancel(); }

        @Override boolean placeOk() { return t > 20 * 45; }

        @Override public String toString() { return "taking it to the build site"; }
    }

    // ---- the world

    /** Baritone mines the source blocks until enough of the item is carried; first out of the base, if in it. */
    final class GatherAction extends Action {
        final Step.Gather g;
        /** The items that count (more than one when any kind will do: any log). */
        final List<Item> items = new ArrayList<>();
        final List<Block> blocks = new ArrayList<>();
        /** What is looked for, in notes: the block ("oak_log"), or "any_log". */
        final String what;
        int target, best, lastGain, retries, idle, refusedAt, leaveT;
        /** A chance drop it is walking to, for how long, and the ones it could not get (entity ids). */
        net.minecraft.world.entity.item.ItemEntity drop;
        BlockPos dropAim;
        int dropT;
        final Set<Integer> dropsLeft = new HashSet<>();
        /** The lowest it has stood in this step: digging down to a deep ore counts as getting somewhere. */
        int lowestY = Integer.MAX_VALUE;
        String sub;
        java.util.Set<BlockPos> never;
        int[] spot;
        // the seed map (SeedMap): where the blocks grow, when none are in sight
        java.util.concurrent.CompletableFuture<List<SeedMap.Spot>> seedQ;
        List<SeedMap.Spot> spots;
        int spotIdx = -1, spotT, arriveT, spotWalks, stopsFar;
        double stopD;
        boolean seeding, seedDone;
        // exact trunks (TreeScan, singleplayer): looked up when no log is in sight, Baritone gives up, or it gets nowhere
        java.util.concurrent.CompletableFuture<List<TreeScan.Trunk>> treeQ;
        List<TreeScan.Trunk> trunks;
        int trunkIdx = -1, trunkT, trunkLimit, trunkWalks, scans, scanWait, movedT;
        long scanAt, scanGame;
        double trunkBest;
        boolean locating;
        final java.util.Set<BlockPos> tried = new HashSet<>();
        /** Trunks it got stuck going to (or stood at without getting a log): the trees around them count as out of reach. */
        final List<BlockPos> unreachable = new ArrayList<>();
        BlockPos arrived;
        double anchorX = Double.NaN, anchorZ;

        GatherAction(Step.Gather g) {
            this.g = g;
            this.what = g.anyKind() ? g.label() : g.source().blocks().get(0);
            for (String i : g.anyOf()) { Item it = GameFacts.item(i); if (it != Items.AIR) items.add(it); }
            for (String b : g.source().blocks()) { Block bl = GameFacts.block(b); if (bl != null) blocks.add(bl); }
        }

        /** A column outside the base: towards the build site if that is outside, else away from the base's middle. */
        int[] leaveSpot(Minecraft mc) {
            double cx = (storage.x0 + storage.x1) / 2.0, cz = (storage.z0 + storage.z1) / 2.0;
            double dx, dz;
            if (!storage.inBase(home.getX(), home.getZ(), 8)) { dx = home.getX() - cx; dz = home.getZ() - cz; }
            else { dx = mc.player.getX() - cx; dz = mc.player.getZ() - cz; }
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len < 1) { dx = 1; dz = 0; len = 1; }
            dx /= len; dz /= len;
            for (int i = 0; i < escapes; i++) { double t0 = dx; dx = -dz; dz = t0; }   // a quarter turn per escape
            double half = Math.max(storage.x1 - storage.x0, storage.z1 - storage.z0) / 2.0;
            double dist = half * 1.42 + 16 + 24 * escapes;
            return new int[] {(int) Math.round(cx + dx * dist), (int) Math.round(cz + dz * dist)};
        }

        @Override String tick(Minecraft mc) {
            String r = step(mc);
            if (r != null || locating || seeding || "leave".equals(sub)) letGo(mc);   // (something else has the bot now)
            return r;
        }

        private String step(Minecraft mc) {
            LocalPlayer p = mc.player;
            int now = 0;
            for (Item it : items) now += count(p, it);
            if (sub == null) {
                target = now + g.count();
                best = now;
                sub = storage != null && storage.hasBase && storage.inBase(p.getX(), p.getY(), p.getZ(), 8) ? "leave" : "mine";
                if (sub.equals("leave")) { spot = leaveSpot(mc); leaveT = 0; }
                t = 0;
            }
            if (sub.equals("leave")) {
                phase = "walking out of the base to gather " + g.label();
                boolean out = !storage.inBase(p.getX(), p.getY(), p.getZ(), 8) && (escapes == 0 || Math.abs(p.getX() - spot[0]) + Math.abs(p.getZ() - spot[1]) < 12);
                if (out) { GatherWalk.cancel(); sub = "mine"; t = 0; return null; }
                if (leaveT++ == 0 || (!GatherWalk.walking() && leaveT % 40 == 0)) GatherWalk.walkXZ(spot[0], spot[1]);
                if (leaveT > 20 * 120) return "could not walk out of the base";
                return null;
            }
            if (t++ == 0) {
                toolToHotbar(mc, g.source().tools());
                refusedAt = BaseGuard.refused();
                lastGain = t;
                never = baseBlocks(mc);
                if (!OwnWalk.placedCells().isEmpty()) { never = new java.util.HashSet<>(never); never.addAll(OwnWalk.placedCells()); }   // (own walker: its pillars and bridges stay; mined back they are put down again on the next way home, a loop)
                int base = never.size();
                int wet = underWater(mc, never);
                if (wet > 0) note("  " + wet + " " + g.source().blocks().get(0) + " under water left out of mining (Baritone does not mine it there)");
                GatherMine.items(items);
                if (!GatherMine.mine(blocks, never)) note("  (could not hand Baritone the base's blocks to leave alone; the base guard still refuses them)");
                else if (base > 0) note("  " + base + " " + what + "-like blocks of the base left out of mining");
                phase = toString();
                return null;
            }
            if (now >= target) { GatherWalk.cancel(); return OK; }
            // the tool broke: Baritone goes on mining the stone with a bare hand, which drops nothing, and the step
            // never ends (the planner only makes the next tool between steps): end it, the next plan makes the tool
            if (!g.source().tools().isEmpty() && !carriesAny(p, g.source().tools())) {
                GatherWalk.cancel();
                note("  no " + String.join("/", g.source().tools().subList(0, Math.min(2, g.source().tools().size()))) + (g.source().tools().size() > 2 ? "/..." : "") + " left (it broke): the plan makes one, then goes on with " + what);
                return OK;
            }
            if (now > best) { best = now; lastGain = t; arrived = null; }   // (the trunk it stands at gave logs)
            // (deep ores) 120 blocks of shaft or staircase take 2-5 minutes with no item: a new depth counts as a gain
            boolean deep = mcb.gather.Sources.DEEP.contains(g.source().item()) || mcb.gather.Sources.CAVE.contains(g.source().item());
            if (deep && p.getBlockY() <= lowestY - 3) { lowestY = p.getBlockY(); lastGain = t; }
            if (BaseGuard.refused() > refusedAt) {
                // Baritone went for a block of the base: stop, and gather further out
                letGo(mc);
                GatherWalk.cancel();
                escapes++;
                note("  Baritone went for the base's own " + mc.level.getBlockState(BaseGuard.lastRefused()).getBlock().getName().getString() + " at " + BaseGuard.lastRefused().toShortString() + " (refused); going further out");
                if (escapes > 3) return "Baritone keeps going for the base's own blocks";
                sub = "leave";
                spot = leaveSpot(mc);
                leaveT = 0;
                return null;
            }
            // where it has been: "not moving" = less than 3 blocks sideways in the time asked about
            if (Double.isNaN(anchorX) || Math.abs(p.getX() - anchorX) + Math.abs(p.getZ() - anchorZ) > 3) { anchorX = p.getX(); anchorZ = p.getZ(); movedT = t; }
            if (locateStep(mc)) return null;
            if (seedStep(mc)) return null;
            if (pickUp(mc)) return null;
            if (handPos != null || (p.isInWater() && t - lastGain > 20 * 30 && t % 20 == 0)) { if (handMine(mc)) return null; }
            if (!GatherMine.mining()) {
                if (++idle > 40) {
                    if (retries >= 4 && best <= target - g.count() && startLocate(mc, "Baritone found no " + what + " to mine")) { idle = 0; return null; }
                    // (seen: 1 sand short, the near sand under water and left out of mining: Baritone found none,
                    // and the seed map - asked only after 45 s with none in sight - never came, as this round ends
                    // first; thrice, then the run ended) Baritone found none: the seed map now, even with some in sight
                    if (retries >= 4 && !seedDone && !seeding && SeedMap.knows(mc, g.source().blocks())) { seedForce = true; idle = 0; retries = 0; return null; }
                    if (++retries > 4) return best > target - g.count() ? OK : "Baritone found no " + what + " to mine";
                    idle = 0;
                    GatherMine.mine(blocks, never == null ? java.util.Set.of() : never);
                }
            } else idle = 0;
            // no new item for 3 minutes: take what there is (the next round plans again), or give up if nothing came
            // (a chance drop: 10 minutes, an apple is 1 in 200 leaves)
            if (t - lastGain > 20 * (mcb.gather.Sources.CHANCE.contains(g.source().item()) ? 600 : 180)) {
                GatherWalk.cancel();
                return best > target - g.count() ? OK : "no " + g.label() + " gathered in " + (mcb.gather.Sources.CHANCE.contains(g.source().item()) ? 10 : 3) + " minutes";
            }
            return null;
        }

        /**
         * True while the tree scan is in charge (looking trunks up or walking to one); false = Baritone mines. Asked
         * right away when no log is in sight (the client may see only 2 chunks), after 40 s without a log while
         * standing still (Baritone stuck, in water or a pit), after 90 s without a log, or when Baritone gives up.
         * At most 4 scans per gather step; after that, or with no trunk found, the seed map and Baritone as before.
         */
        boolean locateStep(Minecraft mc) {
            if (!locating) {
                if (t % 20 != 2 || scans >= 4 || !TreeScan.available(mc, blocks)) return false;
                String why = null;
                if (t == 2 && inSight(mc, 32) == null) why = "no " + what + " in sight";
                else if (t - lastGain > 20 * 40 && t - movedT > 20 * 20) why = "no " + what + " for " + (t - lastGain) / 20 + " s and not moving";
                else if (t - lastGain > 20 * 90) why = "no " + what + " for " + (t - lastGain) / 20 + " s";
                if (why == null) return false;
                return startLocate(mc, why);
            }
            idle = 0;
            if (trunks != null && t - lastGain > 20 * 180) {
                // 3 minutes without a log or getting closer to one: the step's own timer decides (below)
                note("  no " + what + " and no nearer to a tree for 3 minutes; stopping the tree walk");
                locating = false;
                scans = 99;
                GatherWalk.cancel();
                return false;
            }
            if (trunks == null) {
                // the no-gain timer waits for the first scan only (at most 90 s); a later scan comes out of the step's 3 minutes,
                // for the wall time it took (scanCredit)
                if (scans == 1) lastGain = t;
                if (!treeQ.isDone()) {
                    // (the search's own budget is a minute of wall time: at /tick rate 100, 90 s of ticks alone are 18 s)
                    if (mcb.gather.GameTimers.scanTooLong(++scanWait, System.nanoTime() - scanAt)) { note("  tree scan took too long"); lastGain += scanCredit(); scans = 99; return endLocate(); }
                    return true;
                }
                lastGain += scanCredit();
                try { trunks = treeQ.join(); } catch (RuntimeException e) { trunks = List.of(); note("  tree scan failed: " + e); }
                note("  tree scan: " + (trunks.isEmpty() ? "no " + what + " trunk within " + TreeScan.RADIUS + " blocks" : trunks.size() + " trunks, nearest " + trunks.get(0)));
                if (trunks.isEmpty()) { scans = 99; return endLocate(); }
            }
            TreeScan.Trunk tr = trunkIdx >= 0 ? trunks.get(trunkIdx) : null;
            LocalPlayer p = mc.player;
            if (tr != null) {
                double dx = p.getX() - (tr.pos().getX() + 0.5), dz = p.getZ() - (tr.pos().getZ() + 0.5);
                // the no-gain timer waits only while it gets closer (8 blocks at a time): walking in circles or
                // standing in a pit ends the step after 3 minutes as before, so the round can plan again
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d < trunkBest - 8) { trunkBest = d; lastGain = t; }
                if (dx * dx + dz * dz < 4.5 * 4.5 && Math.abs(p.getY() - tr.pos().getY()) < 6) {
                    note("  at the " + what + " trunk " + tr.pos().toShortString() + "; mining");
                    arrived = tr.pos();
                    lastGain = t;   // (time for Baritone to mine it)
                    return endLocate();
                }
            }
            boolean late = tr != null && trunkT > trunkLimit;
            boolean stuck = tr != null && trunkT > 20 * 25 && t - movedT > 20 * 25;
            if (tr == null || late || stuck || trunkWalks > 8) {
                if (tr != null) { tried.add(tr.pos()); unreachable.add(tr.pos()); note("  " + (stuck ? "stuck on the way to " : late ? "could not reach in time " : "Baritone found no path to ") + tr + "; next trunk"); }
                // the next one not tried yet, nearest to where it stands now (it may have walked away from the list's start)
                int bi = -1;
                double bd = Double.MAX_VALUE;
                for (int i = 0; i < trunks.size(); i++) {
                    TreeScan.Trunk c = trunks.get(i);
                    if (tried.contains(c.pos()) || nearUnreachable(c.pos())) continue;
                    double ex = p.getX() - c.pos().getX(), ez = p.getZ() - c.pos().getZ();
                    double sc = (Math.sqrt(ex * ex + ez * ez) + 2 * Math.abs(p.getY() - c.pos().getY())) * (c.wet() ? 3 : 1);
                    if (sc < bd) { bd = sc; bi = i; }
                }
                if (bi < 0 || trunkIdx >= 0 && countTried() >= 6) return endLocate();
                trunkIdx = bi;
                tr = trunks.get(bi);
                trunkT = 0;
                trunkWalks = 1;
                trunkBest = Math.sqrt(Math.pow(p.getX() - tr.pos().getX(), 2) + Math.pow(p.getZ() - tr.pos().getZ(), 2));
                trunkLimit = 20 * (45 + (int) Math.sqrt(Math.pow(p.getX() - tr.pos().getX(), 2) + Math.pow(p.getZ() - tr.pos().getZ(), 2)) / 2);
                note("  walking to the " + what + " trunk " + tr);
                phase = "walking to a tree for " + g.label();
                GatherWalk.getTo(tr.pos());
                return true;
            }
            trunkT++;
            if (trunkT % 40 == 0 && !GatherWalk.walking()) { trunkWalks++; GatherWalk.getTo(tr.pos()); }
            return true;
        }

        boolean nearUnreachable(BlockPos q) {
            for (BlockPos u : unreachable) if (Math.abs(u.getX() - q.getX()) + Math.abs(u.getZ() - q.getZ()) <= 16) return true;
            return false;
        }

        /** Trunks given up on or reached in this scan's list. */
        int countTried() {
            int n = 0;
            for (TreeScan.Trunk c : trunks) if (tried.contains(c.pos())) n++;
            return n;
        }

        boolean startLocate(Minecraft mc, String why) {
            if (locating || scans >= 4 || !TreeScan.available(mc, blocks)) return false;
            scans++;
            locating = true;
            // looking again after standing at a trunk with no log to show for it: that tree (and its neighbours) is out of reach
            if (arrived != null && scans > 1) { unreachable.add(arrived); arrived = null; }
            // stuck where it stands (in water, in a pit) with logs in reach that Baritone cannot get: the trees here are out of reach
            if (why.contains("not moving")) unreachable.add(mc.player.blockPosition());
            List<BlockPos> far = new ArrayList<>(unreachable);
            trunks = null;
            trunkIdx = -1;
            scanWait = 0;
            scanAt = System.nanoTime();
            scanGame = mcbc.GameTime.ms();
            GatherWalk.cancel();
            treeQ = TreeScan.find(mc, blocks, mc.player.blockPosition(), tried,
                q -> storage != null && storage.hasBase && storage.inBase(q.getX(), q.getZ(), 4)
                    || far.stream().anyMatch(u -> Math.abs(u.getX() - q.getX()) + Math.abs(u.getZ() - q.getZ()) <= 16));
            note("  " + why + ": looking for trees in the world (scan " + scans + ")");
            phase = "looking for trees for " + g.label();
            return true;
        }

        /** The ticks of this scan the step's 3 minutes are not charged for (none outside step mode). */
        int scanCredit() {
            return scans == 1 ? 0 : mcb.gather.GameTimers.scanCredit(scanWait, mcbc.GameTime.ms() - scanGame, System.nanoTime() - scanAt);
        }

        boolean endLocate() {
            if (trunks != null && trunkIdx >= 0) tried.add(trunks.get(trunkIdx).pos());
            locating = false;
            GatherWalk.cancel();
            GatherMine.mine(blocks, never == null ? java.util.Set.of() : never);
            phase = toString();
            movedT = t;
            return false;
        }

        BlockPos handPos;
        int handT;
        /** Baritone found none: ask the seed map now (seedStep). */
        boolean seedForce, seedForced;

        /**
         * In water next to a wanted block that Baritone does not break: break it by hand. Seen in a swamp: an
         * oak growing out of 2-deep water, the bot swimming beside the trunk, Baritone aiming at it (path to stand on
         * the trunk) for 9 minutes without a click. True while breaking; hands back to Baritone when the block is gone or
         * after 40 s.
         */
        boolean handMine(Minecraft mc) {
            LocalPlayer p = mc.player;
            if (handPos == null) {
                handPos = reachableWanted(mc);
                boolean far = handPos == null;
                // (seen in a swamp: the bot floated 3 minutes among hanging vines with the nearest oak 5 blocks off,
                // Baritone "pathing" without a step) none in reach: swim to the nearest one first
                if (far) handPos = nearestWanted(mc, 12);
                if (handPos == null) return false;
                GatherWalk.cancel();
                handT = 0;
                note("  in water " + (far ? "and stuck, " + g.source().blocks().get(0) + " at " + handPos.toShortString() + ": swimming to it to break it by hand"
                    : "beside " + g.source().blocks().get(0) + " at " + handPos.toShortString() + " and Baritone does not break it: breaking it by hand"));
            }
            if (!blocks.contains(mc.level.getBlockState(handPos).getBlock()) || ++handT > 20 * 40) {
                mc.options.keyUp.setDown(false);
                mc.options.keyJump.setDown(false);
                if (blocks.contains(mc.level.getBlockState(handPos).getBlock())) mc.gameMode.stopDestroyBlock();
                handPos = null;
                idle = 0;
                GatherMine.mine(blocks, never == null ? java.util.Set.of() : never);
                return false;
            }
            net.minecraft.world.phys.Vec3 eye = p.getEyePosition(), c = net.minecraft.world.phys.Vec3.atCenterOf(handPos);
            double dx = c.x - eye.x, dy = c.y - eye.y, dz = c.z - eye.z;
            p.setYRot((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90f);
            p.setXRot((float) -(Mth.atan2(dy, Math.sqrt(dx * dx + dz * dz)) * Mth.RAD_TO_DEG));
            mc.options.keyJump.setDown(p.isInWater());   // keep the head out: 5x slower under water
            // not in reach yet: swim towards it (the view already points at it). In reach is enough, seen or not (the
            // server checks reach only, as the builder's ANYFACE): a swamp oak stands in a canopy of leaves at
            // the water line, and waiting to see it kept the bot swimming into the leaves
            boolean inReach = c.distanceToSqr(eye) < 4.3 * 4.3;
            mc.options.keyUp.setDown(!inReach);
            if (!inReach) return true;
            Direction face = Direction.getApproximateNearest(-dx, -dy, -dz);
            if (mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult bh && bh.getBlockPos().equals(handPos)) face = bh.getDirection();
            // (Baritone picks the tool for its own breaks only: the hand may still hold its scaffolding)
            List<String> tools = g.source().tools();
            if (!tools.isEmpty()) hold(mc, st -> tools.contains(GameFacts.id(st.getItem())));
            mc.gameMode.continueDestroyBlock(handPos, face);
            p.swing(InteractionHand.MAIN_HAND);
            return true;
        }

        /** The nearest wanted block (not the base's) within r of the eye, seen or not. */
        BlockPos nearestWanted(Minecraft mc, int r) {
            net.minecraft.world.phys.Vec3 eye = mc.player.getEyePosition();
            BlockPos e = BlockPos.containing(eye);
            BlockPos best = null; double bd = (double) r * r;
            for (BlockPos q : BlockPos.betweenClosed(e.offset(-r, -4, -r), e.offset(r, 6, r))) {
                if (!blocks.contains(mc.level.getBlockState(q).getBlock()) || (never != null && never.contains(q))) continue;
                if (storage != null && storage.inBase(q.getX(), q.getZ(), 0)) continue;
                double d = net.minecraft.world.phys.Vec3.atCenterOf(q).distanceToSqr(eye);
                if (d < bd) { best = q.immutable(); bd = d; }
            }
            return best;
        }

        /** The nearest wanted block (not the base's) within reach with nothing solid between the eye and it. */
        BlockPos reachableWanted(Minecraft mc) {
            LocalPlayer p = mc.player;
            net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
            BlockPos e = BlockPos.containing(eye);
            BlockPos best = null; double bd = 4.5 * 4.5;
            for (BlockPos q : BlockPos.betweenClosed(e.offset(-4, -4, -4), e.offset(4, 4, 4))) {
                if (!blocks.contains(mc.level.getBlockState(q).getBlock()) || (never != null && never.contains(q))) continue;
                net.minecraft.world.phys.Vec3 c = net.minecraft.world.phys.Vec3.atCenterOf(q);
                double d = c.distanceToSqr(eye);
                if (d >= bd) continue;
                var hit = mc.level.clip(new net.minecraft.world.level.ClipContext(eye, c, net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, p));
                if (hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK && !hit.getBlockPos().equals(q)) continue;
                best = q.immutable(); bd = d;
            }
            return best;
        }

        /**
         * True while it walks to a chance drop (flint, a sapling, an apple, seeds) lying near: Baritone only goes after
         * what a block surely drops. Ten seconds for each, then back to mining.
         */
        boolean pickUp(Minecraft mc) {
            if (handPos != null || !mcb.gather.Sources.CHANCE.contains(g.source().item())) return false;
            if (drop == null) {
                if (t % 20 != 10) return false;
                double bd = Double.MAX_VALUE;
                for (var e : mc.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, mc.player.getBoundingBox().inflate(10, 5, 10))) {
                    double d = e.distanceToSqr(mc.player);
                    // (one still falling out of the canopy would put the goal in mid-air: wait for it to land)
                    if (d < bd && (e.onGround() || e.isInWater()) && !dropsLeft.contains(e.getId()) && items.contains(e.getItem().getItem())
                        && (storage == null || !storage.inBase(e.getX(), e.getZ(), 0))) { drop = e; bd = d; }
                }
                if (drop == null) return false;
                GatherWalk.cancel();   // (the own miner too)
                dropT = 0;
                dropAim = drop.blockPosition();
                GatherBaritone.walkNear(dropAim, 0);
                return true;
            }
            if (drop.isRemoved() || ++dropT > 200) {
                if (!drop.isRemoved()) dropsLeft.add(drop.getId());
                drop = null;
                idle = 0;
                GatherWalk.cancel();
                GatherMine.mine(blocks, never == null ? java.util.Set.of() : never);
                return false;
            }
            if (!drop.blockPosition().equals(dropAim) && (drop.onGround() || drop.isInWater())) {   // it slid or floated off
                dropAim = drop.blockPosition();
                GatherBaritone.walkNear(dropAim, 0);
            }
            return true;
        }

        /** True while the seed map is in charge (looking places up or walking to one); false = Baritone mines. */
        boolean seedStep(Minecraft mc) {
            if (!seeding) {
                if (!seedForce) {
                    if (seedDone || t - lastGain < 20 * 45 || t % 100 != 0) return false;
                    if (!SeedMap.knows(mc, g.source().blocks()) || inSight(mc, 64) != null) return false;
                    // emerald lies hidden in a mountain's stone: in a mountain biome Baritone's own digging is the search
                    if (g.source().item().equals("emerald") && SeedMap.growsHere(mc, g.source().blocks())) return false;
                }
                seedForced = seedForce;
                seedForce = false;
                seeding = true;
                letGo(mc);
                GatherWalk.cancel();
                seedQ = SeedMap.find(mc, g.source().blocks(), mc.player.getBlockX(), mc.player.getBlockZ(), 2048);
                note(seedForced ? "  Baritone found no " + what + " near: asking the seed map" : "  no " + what + " in sight for 45 s: asking the seed map");
            }
            lastGain = t;   // (the no-gain timers wait while it travels)
            idle = 0;
            if (spots == null) {
                if (!seedQ.isDone()) return true;
                try { spots = seedQ.join(); } catch (RuntimeException e) { spots = List.of(); note("  seed map failed: " + e); }
                note("  seed map: " + (spots.isEmpty() ? "nothing grows it within 2048 blocks" : spots.size() + " places, nearest " + spots.get(0)));
            }
            // (forced: what is in sight at the start is what Baritone does not get; look again 30 s into the walk)
            BlockPos seen = t % 40 == 0 && !(seedForced && (spotIdx < 0 || spotIdx == 0 && spotT < 20 * 30)) ? inSight(mc, 32) : null;
            if (seen != null) {
                note("  found " + what + " at " + seen.toShortString() + "; mining");
                return endSeeding(mc);
            }
            if (spotIdx < 0 || arriveT > 60 || stopsFar > 2 || spotT > 20 * (120 + spots.get(spotIdx).dist() / 2)) {
                if (spotIdx >= 0 && arriveT > 60) note("  nothing in sight at " + spots.get(spotIdx) + "; next place");
                else if (spotIdx >= 0) note("  could not reach " + spots.get(spotIdx) + " in time; next place");
                spotIdx++;
                if (spotIdx >= spots.size()) return endSeeding(mc);
                SeedMap.Spot s = spots.get(spotIdx);
                note("  seed map: walking to " + s);
                phase = "walking to " + s.biome() + " for " + g.label();
                GatherWalk.walkXZ(s.x(), s.z());
                spotT = 0;
                arriveT = 0;
                spotWalks = 0;
                stopsFar = 0;
                stopD = Double.MAX_VALUE;
                return true;
            }
            spotT++;
            SeedMap.Spot s = spots.get(spotIdx);
            double dx = mc.player.getX() - s.x(), dz = mc.player.getZ() - s.z();
            // (a walk that stopped more than 64 blocks short has not arrived: asked again below; twice in a row without 32 blocks of headway: the next place)
            boolean near = dx * dx + dz * dz < 64 * 64, ended = near && spotT > 60 && !GatherWalk.walking();
            if (ended && arriveT == 0 && spotWalks < 8 && dx * dx + dz * dz >= 12 * 12) {
                // the walk ended on the way (called off to swim up for air, or one path search failed): on to the place
                if (spotT % 40 == 0) { spotWalks++; GatherWalk.walkXZ(s.x(), s.z()); }
                return true;
            }
            if (arriveT > 0 || dx * dx + dz * dz < 12 * 12 || ended) {
                if (arriveT++ == 0) GatherWalk.cancel();
                if (arriveT % 20 == 0) {
                    BlockPos b = inSight(mc, 48);
                    if (b != null) { note("  found " + what + " at " + b.toShortString() + " near " + s + "; mining"); return endSeeding(mc); }
                }
            } else if (spotT % 100 == 0 && !GatherWalk.walking()) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d < stopD - 32) { stopD = d; stopsFar = 0; }
                if (++stopsFar <= 2) GatherWalk.walkXZ(s.x(), s.z());
            }
            return true;
        }

        boolean endSeeding(Minecraft mc) {
            seeding = false;
            seedDone = true;
            GatherWalk.cancel();
            // (where it walked to there is other sand under water; the base's blocks stay left out, loaded here or not; the own walker's pillars)
            if (never == null) never = new HashSet<>();
            never.addAll(baseBlocks(mc));
            never.addAll(OwnWalk.placedCells());
            underWater(mc, never);
            GatherMine.mine(blocks, never);
            phase = toString();
            lastGain = t;
            return false;
        }

        /** Never to be mined: the base's own blocks, and sand and the like under water (see {@link #underWater}). */
        boolean leftOut(Minecraft mc, BlockPos q) {
            if (never != null && never.contains(q)) return true;
            if (storage != null && storage.hasBase && q.getX() >= storage.x0 && q.getX() <= storage.x1 && q.getZ() >= storage.z0
                && q.getZ() <= storage.z1 && q.getY() >= storage.yLo && q.getY() <= storage.yHi) return true;
            return mc.level.getBlockState(q).getBlock() instanceof net.minecraft.world.level.block.FallingBlock
                && mc.level.getFluidState(q.above()).is(net.minecraft.tags.FluidTags.WATER);
        }

        /** The nearest of the source blocks it may take (not {@link #leftOut}) within r sideways (y -12..+24; cave plants: from the world's bottom), or null. */
        BlockPos inSight(Minecraft mc, int r) {
            BlockPos p = mc.player.blockPosition();
            Set<Block> want = new HashSet<>(blocks);
            BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
            BlockPos best = null;
            long bd = Long.MAX_VALUE;
            // cave plants grow far under the surface the bot stands on
            int low = SeedMap.underground(mc, g.source().blocks()) ? Math.min(-12, mc.level.getMinY() - p.getY()) : -12;
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                long d2 = (long) dx * dx + (long) dz * dz;
                if (d2 > (long) r * r || d2 >= bd) continue;
                for (int dy = low; dy <= 24; dy++) {
                    q.set(p.getX() + dx, p.getY() + dy, p.getZ() + dz);
                    if (want.contains(mc.level.getBlockState(q).getBlock()) && !leftOut(mc, q)) { best = q.immutable(); bd = d2; break; }
                }
            }
            return best;
        }

        @Override void stop(Minecraft mc) { GatherWalk.cancel(); letGo(mc); }

        @Override void letGo(Minecraft mc) {
            if (handPos == null) return;
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            if (mc.gameMode != null) mc.gameMode.stopDestroyBlock();   // (null after a kick or a server stop)
            handPos = null;
        }

        // leaving may break outside the base (GatherRun.tickRun turns breaking off within 2 of the base): a pit dug by the
        // previous round just inside the 8-block margin is otherwise a trap (no break, no scaffolding: no path out)
        @Override boolean breakOk() { return true; }

        @Override boolean breakInBase() { return "mine".equals(sub); }

        @Override boolean wayOut() { return "leave".equals(sub); }

        /** The blocks of this kind in the base (around its containers' heights): never mined. */
        /**
         * Falling blocks (sand, gravel) with water right above them within 48 blocks: added to {@code out}, so Baritone
         * looks past them. It does not mine them there: failing runs started the sand round with the nearest
         * sand under water, stayed there (hand breaks, swimming up for air) until "Baritone found no sand"; the passing
         * runs started where its nearest sand was dry. Returns how many.
         */
        int underWater(Minecraft mc, java.util.Set<BlockPos> out) {
            boolean falling = false;
            for (Block b : blocks) if (b instanceof net.minecraft.world.level.block.FallingBlock) falling = true;
            if (!falling) return 0;
            BlockPos p = mc.player.blockPosition();
            BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos(), a = new BlockPos.MutableBlockPos();
            int n = 0;
            for (int x = -48; x <= 48; x++) for (int z = -48; z <= 48; z++) for (int y = -24; y <= 24; y++) {
                q.set(p.getX() + x, p.getY() + y, p.getZ() + z);
                if (!blocks.contains(mc.level.getBlockState(q).getBlock())) continue;
                if (mc.level.getFluidState(a.set(q.getX(), q.getY() + 1, q.getZ())).is(net.minecraft.tags.FluidTags.WATER) && out.add(q.immutable())) n++;
            }
            return n;
        }

        java.util.Set<BlockPos> baseBlocks(Minecraft mc) {
            java.util.Set<BlockPos> out = new HashSet<>();
            if (storage == null || !storage.hasBase) return out;
            Set<Block> kinds = new HashSet<>(blocks);
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (Storage.Box b : storage.boxes) { lo = Math.min(lo, b.pos.getY()); hi = Math.max(hi, b.pos.getY()); }
            lo = Math.max(mc.level.getMinY(), storage.yLo);
            hi = Math.min(mc.level.getMaxY(), storage.yHi);
            BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
            for (int x = storage.x0; x <= storage.x1; x++) for (int z = storage.z0; z <= storage.z1; z++) for (int y = lo; y <= hi; y++)
                if (kinds.contains(mc.level.getBlockState(q.set(x, y, z)).getBlock())) out.add(q.immutable());
            return out;
        }

        @Override public String toString() { return "gathering " + g.count() + " " + g.label(); }
    }

    /** Walks to (or places) a station, then opens it; the subclass works the open menu. */
    private abstract class StationAction extends Action {
        final Block station;
        BlockPos pos;
        int phaseT, walkT, holdWait, digs, jumps, sneakT;
        boolean roamed;
        BlockPos digPos, jumpBase;
        String sub = "find";

        StationAction(Block station) { this.station = station; }

        /** Null while getting the station open; OK once open; else a failure. */
        String open(Minecraft mc) {
            LocalPlayer p = mc.player;
            switch (sub) {
                case "find" -> {
                    pos = findStation(mc, station, STATION_R);
                    if (pos == null) {
                        BlockPos spot = placeSpot(mc, false);
                        if (spot == null && digs < 3 && (digPos = digSpot(mc)) != null) {
                            // no free cell in reach at all (a 1x1 shaft, a hole in a tree's leaves): break one beside the feet
                            digs++;
                            note("  no room for a " + GameFacts.id(station.asItem()) + ": breaking " + GameFacts.id(mc.level.getBlockState(digPos).getBlock().asItem()) + " at " + digPos.toShortString() + " to make some");
                            sub = "dig";
                            phaseT = 0;
                            return null;
                        }
                        if (spot == null && !roamed) {
                            // a narrow pit or a tunnel: go back towards the build site (open ground) and look again
                            roamed = true;
                            sub = "roam";
                            walkT = 0;
                            return null;
                        }
                        if (spot == null && jumps < 2 && jumpBase(mc) != null) {
                            // (0.9.9) nothing beside it (the top of a 1x1 stump, a ledge): jump and put it down under itself
                            jumps++;
                            jumpBase = jumpBase(mc);
                            note("  no room beside it: jumping to put the " + GameFacts.id(station.asItem()) + " down under itself");
                            sub = "jump";
                            phaseT = 0;
                            holdWait = 0;
                            return null;
                        }
                        if (spot == null) return "no room to put down a " + GameFacts.id(station.asItem());
                        if (!hold(mc, s -> s.is(station.asItem()))) return "no " + GameFacts.id(station.asItem()) + " carried";
                        if (holdWait++ < 2) return null;   // (the swap onto the hotbar reaches the server first)
                        holdWait = 0;
                        useOn(mc, spot.below(), Direction.UP);
                        pos = spot;
                        sub = "placed";
                        phaseT = 0;
                        return null;
                    }
                    sub = "walk";
                    walkT = 0;
                    return null;
                }
                case "dig" -> {
                    // (the vanilla way: the crosshair on the block's face towards the player - seen from the player's own
                    // column - and the attack key held; continueAttack breaks it with the hand's best tool)
                    boolean gone = mc.level.getBlockState(digPos).isAir();
                    if (gone && AnswerWait.dugPending(phaseT, Answers.settled(mc), Answers.LATE)) {
                        // gone on the client only: a break finished before the server's own count allows it comes back for
                        // a few ticks, and the station would be put into a full cell (nothing is hit meanwhile)
                        phaseT++;
                        mc.options.keyAttack.setDown(false);
                        AimFree.digTarget = null;
                        return null;
                    }
                    // (aim-free, 0.9.9: AimFree puts the hit on digPos itself, so where the crosshair rests does not matter)
                    boolean elsewhere = !AimFree.ON && phaseT > 10 && !(mc.hitResult instanceof BlockHitResult bh && bh.getBlockPos().equals(digPos));
                    if (gone || elsewhere || ++phaseT > 200) {
                        mc.options.keyAttack.setDown(false);
                        AimFree.digTarget = null;
                        if (!gone) badSpots.add(digPos);
                        sub = "find";
                        return null;
                    }
                    if (phaseT == 1) holdBestTool(mc, mc.level.getBlockState(digPos));
                    AimFree.digTarget = digPos;
                    Vec3 mid = Vec3.atCenterOf(digPos);
                    Vec3 eye = p.getEyePosition();
                    double dx = eye.x - mid.x, dz = eye.z - mid.z;
                    Direction face = Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
                    lookAt(p, mid.add(face.getStepX() * 0.5, 0, face.getStepZ() * 0.5));
                    mc.options.keyAttack.setDown(phaseT > 2);   // (the hotbar swap first)
                    return null;
                }
                case "roam" -> {
                    // to the start point's column, at whatever height there is ground: the start point itself can be
                    // in the air by now (a start on a tree top whose trunk the run then took down)
                    if (walkT++ == 0) GatherWalk.walkXZ(home.getX(), home.getZ());
                    if ((walkT > 20 && !GatherWalk.walking()) || walkT > 20 * 90 || placeSpot(mc, false) != null && walkT % 10 == 0) {
                        GatherWalk.cancel();
                        sub = "find";
                    }
                    return null;
                }
                case "jump" -> {
                    if (!hold(mc, st -> st.is(station.asItem()))) { mc.options.keyJump.setDown(false); return "no " + GameFacts.id(station.asItem()) + " carried"; }
                    if (holdWait++ < 2) return null;   // (the swap onto the hotbar reaches the server first)
                    phaseT++;
                    // above the cell it stood in (its box clear of it): the block goes into that cell, on the one below
                    if (p.getY() >= jumpBase.getY() + 1.12 && !p.onGround()) {
                        useOn(mc, jumpBase.below(), Direction.UP);
                        mc.options.keyJump.setDown(false);
                        pos = jumpBase;
                        sub = "placed";
                        phaseT = 0;
                        return null;
                    }
                    mc.options.keyJump.setDown(phaseT > 1 || p.onGround());
                    if (phaseT > 40) { mc.options.keyJump.setDown(false); badSpots.add(jumpBase); sub = "find"; return null; }
                    return null;
                }
                case "placed" -> {
                    // (the client shows its own placement at once; with mcbc.clientRate the server's answer is waited for)
                    var down = AnswerWait.placed(++phaseT, mc.level.getBlockState(pos).is(station), Answers.settled(mc), Answers.LATE);
                    if (down == AnswerWait.Placed.YES) { placedStations.add(pos.immutable()); sub = "walk"; return null; }
                    if (down == AnswerWait.Placed.NO) {
                        // that spot didn't take it: another one, a few times
                        badSpots.add(pos);
                        sub = "find";
                        if (badSpots.size() >= 4) return "could not place the " + GameFacts.id(station.asItem()) + " (tried " + badSpots.size() + " spots)";
                        note("  " + GameFacts.id(station.asItem()) + " did not go down at " + pos.toShortString() + "; another spot");
                    }
                    return null;
                }
                case "walk" -> {
                    if (inReach(p, pos)) { GatherWalk.cancel(); sub = "open"; phaseT = 0; return null; }
                    if (walkT++ == 0 || !GatherWalk.walking()) GatherWalk.walkNear(pos, 2);
                    if (walkT > 20 * 40) {
                        // (seen: the same table across swamp water, three rounds in a row, then the run ended) not
                        // this one again: the next plan sees no station near and makes and puts down a new one
                        GatherWalk.cancel();
                        unreachable.add(pos);
                        return "could not walk to the " + GameFacts.id(station.asItem()) + " at " + pos.toShortString() + " (a new one next time)";
                    }
                    return null;
                }
                case "open" -> {
                    if (phaseT == 0) {
                        if (!mc.level.getBlockState(pos).is(station)) { sub = "find"; return null; }
                        if (SneakWait.more(sneakT, p.isSecondaryUseActive())) {
                            if (SneakWait.last(++sneakT)) Chests.emptyHand(mc);
                            if (!inReach(p, pos)) sub = "walk";   // (the drop it sneaks in may have carried it off)
                            return null;
                        }
                        Direction face = facing(p, pos);
                        useOn(mc, pos, face);
                    }
                    if (isOpen(p.containerMenu) && Answers.filled(p.containerMenu)) { sub = "opened"; return OK; }
                    if (++phaseT > OPEN_WAIT + Answers.LATE) { phaseT = 0; return "the " + GameFacts.id(station.asItem()) + " did not open"; }
                    return null;
                }
                default -> { return OK; }
            }
        }

        abstract boolean isOpen(AbstractContainerMenu m);

        @Override void stop(Minecraft mc) {
            GatherWalk.cancel();
            if ("dig".equals(sub)) { mc.options.keyAttack.setDown(false); AimFree.digTarget = null; }
            if ("jump".equals(sub)) mc.options.keyJump.setDown(false);
            if (mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
        }
    }

    /** Crafts in the 2x2 grid (no screen needed: the inventory's menu is always there) or at a crafting table. */
    private final class CraftAction extends StationAction {
        final Step.Craft c;
        final net.minecraft.world.item.crafting.Recipe<?> recipe;
        int wait, before, state;
        boolean clicked;
        Item outItem = Items.AIR;

        CraftAction(Step.Craft c) {
            super(Blocks.CRAFTING_TABLE);
            this.c = c;
            this.recipe = facts.recipes.get(c.recipe().id());
            if (c.recipe().station() == Recipe.Station.HAND) sub = "opened";
        }

        @Override boolean isOpen(AbstractContainerMenu m) { return m instanceof CraftingMenu; }

        @Override String tick(Minecraft mc) {
            t++;
            if (recipe == null) return "unknown recipe " + c.recipe().id();
            if (!sub.equals("opened")) {
                String r = open(mc);
                if (r == null || r.equals(OK)) return null;
                return r;
            }
            LocalPlayer p = mc.player;
            AbstractContainerMenu menu = c.recipe().station() == Recipe.Station.HAND ? p.inventoryMenu : p.containerMenu;
            if (c.recipe().station() == Recipe.Station.TABLE && !(menu instanceof CraftingMenu)) return "the crafting table closed";
            if (!clicked) {
                if (menu == p.inventoryMenu && p.containerMenu != menu) { p.closeContainer(); return null; }   // (a container that opened late; the clicks a tick later)
                clicked = true;
                int gw = c.recipe().station() == Recipe.Station.HAND ? 2 : 3;
                List<Optional<Ingredient>> cells = layout(recipe, gw);
                if (cells == null) return "can't lay out " + c.recipe().id();
                Clicks grid = new Clicks(mc, menu);
                MenuWork.Layout lay = MenuWork.layout(grid, cells, c.times(), c.uses(), (ing, i) -> ing.test(menu.slots.get(i).getItem()));
                if (lay.times() <= 0) return "short of the ingredients for " + c.recipe().output();
                outItem = GameFacts.item(c.recipe().output());
                before = outItem == Items.AIR ? 0 : count(p, outItem);
                state = menu.getStateId();
                String r = MenuWork.fill(grid, lay);
                if (r != null) { clearGrid(mc, menu, gw); return r; }
                click(mc, menu, 0, 0, ContainerInput.QUICK_MOVE);
                clearGrid(mc, menu, gw);
                return null;
            }
            // (0.9.9) the step is over when the result shows in the inventory, not after a fixed 6 ticks: a client that
            // runs several ticks per server tick (a low-fps one) ended the step before the server had crafted, and the
            // next round, planning from the old inventory, crafted the same thing again (seen: sticks, fences
            // and doors twice, the build's planks gone). At most 3 seconds once the server has answered; a server that has not
            // (a lag spike of more than 3 s: twice again) gets 30.
            if (!mcb.gather.CraftWait.over(++wait, outItem == Items.AIR || count(p, outItem) > before, menu.getStateId() != state)) return null;
            String over = MenuWork.craftEnd(Math.max(60, wait), outItem != Items.AIR, before, count(p, outItem),
                Chests.freeSlots(p) > 0 || topUp(p, outItem) >= c.recipe().count(), emptyCrafts);
            if (outItem != Items.AIR && count(p, outItem) <= before) emptyCrafts++; else emptyCrafts = 0;
            if (menu != p.inventoryMenu) p.closeContainer();
            return over;
        }

        @Override public String toString() { return "crafting " + c.recipe().output() + " x" + c.times(); }
    }

    /** Puts the input and fuel in a furnace, waits, takes the output. */
    private final class SmeltAction extends StationAction {
        final Step.Smelt s;
        final Ingredient input;
        final Item fuel, output;
        boolean loaded;
        int target, lastGain, best, emptyT;

        SmeltAction(Step.Smelt s) {
            super(Blocks.FURNACE);
            this.s = s;
            var r = facts.recipes.get(s.recipe().id());
            this.input = r instanceof net.minecraft.world.item.crafting.SingleItemRecipe sr ? sr.input() : null;
            this.fuel = GameFacts.item(s.fuel());
            this.output = GameFacts.item(s.recipe().output());
        }

        @Override boolean isOpen(AbstractContainerMenu m) { return m instanceof AbstractFurnaceMenu; }

        @Override String tick(Minecraft mc) {
            String r = work(mc);
            if (r != null) empty(mc);
            return r;
        }

        @Override void stop(Minecraft mc) {
            empty(mc);
            super.stop(mc);
        }

        /** Input and fuel found in a furnace the run did not put down. */
        int inBefore, fuelBefore;

        /** What is still in the furnace (fuel beyond a load of 64, a stopped smelt's input) back into the bag: the plan counts only what is
         *  carried and would get it again. With a full bag it stays. */
        private void empty(Minecraft mc) {
            if (!loaded || mc.player == null || !(mc.player.containerMenu instanceof AbstractFurnaceMenu menu)) return;
            MenuWork.empty(new Leaving(new Clicks(mc, menu), new int[] {inBefore, fuelBefore, 0}));
            mc.player.closeContainer();
        }

        private String work(Minecraft mc) {
            t++;
            if (input == null) return "unknown recipe " + s.recipe().id();
            if (!sub.equals("opened")) {
                String r = open(mc);
                if (r == null || r.equals(OK)) return null;
                return r;
            }
            LocalPlayer p = mc.player;
            if (!(p.containerMenu instanceof AbstractFurnaceMenu menu)) return "the furnace closed";
            if (!loaded) {
                loaded = true;
                // anything else in its slots out first
                Clicks furnace = new Clicks(mc, menu);
                java.util.function.IntPredicate goesIn = i -> input.test(menu.slots.get(i).getItem()) && (s.uses().isEmpty() || s.uses().containsKey(furnace.id(i)));
                for (int i = 0; i < 3; i++) {
                    ItemStack in = menu.getSlot(i).getItem();
                    if (!in.isEmpty() && !(i == 0 && goesIn.test(0)) && !(i == 1 && in.is(fuel))) click(mc, menu, i, 0, ContainerInput.QUICK_MOVE);
                }
                if (!placedStations.contains(pos)) { inBefore = menu.getSlot(0).getItem().getCount(); fuelBefore = menu.getSlot(1).getItem().getCount(); }
                String r = MenuWork.load(new Leaving(furnace, new int[] {inBefore, fuelBefore, 0}), goesIn, i -> menu.slots.get(i).getItem().is(fuel), s.times(), s.fuelCount());
                if (r != null) return r;
                target = count(p, output) + s.times();
                best = 0;
                lastGain = t;
                return null;
            }
            // take what is done as it comes
            ItemStack out = menu.getSlot(2).getItem();
            if (!out.isEmpty() && (out.getCount() >= 8 || menu.getSlot(0).getItem().isEmpty() || count(p, output) + out.getCount() >= target)) click(mc, menu, 2, 0, ContainerInput.QUICK_MOVE);
            int have = count(p, output) + menu.getSlot(2).getItem().getCount();
            if (have > best) { best = have; lastGain = t; }
            if (have >= target && menu.getSlot(2).getItem().isEmpty()) return OK;
            emptyT = menu.getSlot(0).getItem().isEmpty() && menu.getSlot(2).getItem().isEmpty() ? emptyT + 1 : 0;
            if (emptyT > 0 && AnswerWait.furnaceEmpty(emptyT, Answers.LATE)) return OK;
            if (t - lastGain > 20 * 30) {
                return menu.getSlot(1).getItem().isEmpty() && !menu.isLit() ? "the furnace ran out of fuel" : "the furnace stopped smelting";
            }
            phase = "smelting " + s.recipe().output() + " " + Math.max(0, have - (target - s.times())) + "/" + s.times();
            return null;
        }

        @Override public String toString() { return "smelting " + s.times() + " " + s.recipe().output(); }
    }

    /** Back to where the run started, then the build. */
    private final class GoHome extends Action {
        int limit = 20 * 180, lastGain, lastRepath;
        boolean placeEarly, climbAll;
        int settle, settleWait, gateWait;
        boolean homeRead, climbBlocks;
        Map<String, Integer> placedBefore = Map.of();
        double best;
        BlockPos toward;
        @Override String tick(Minecraft mc) {
            LocalPlayer p = mc.player;
            // (the cell Baritone counts the feet in: on soul sand or mud, 1/8 below the cell's floor, blockPosition() is the
            // ground's own cell, and the bot was never home, "feet below the box floor", where Baritone had arrived)
            BlockPos bp = BlockPos.containing(p.getX(), p.getY() + 0.1251, p.getZ());
            if (t == 0) { homeChecked = false; raise = false; }
            // home as the world stands now (the run dug and chopped round the site meanwhile), read once
            // the bot is within 24 blocks of the site: from further off the site's chunks may not be loaded yet, and an
            // unloaded column reads as air (a "pillar of 64")
            // (from the box's nearest side, not its corner: of a box over 22 wide the far side was never within 24)
            if (!homeRead && Math.hypot(Mth.clamp(bp.getX(), origin.getX(), origin.getX() + schem.sx - 1) - bp.getX(), Mth.clamp(bp.getZ(), origin.getZ(), origin.getZ() + schem.sz - 1) - bp.getZ()) < 24
                    && mc.level.isLoaded(origin) && mc.level.isLoaded(home)) {
                homeRead = true;
                BlockPos before = home;
                BlockPos h = standHome(mc.level, homeFor(home, schem, origin), schem, origin, badHomes);
                // (nothing right beside the box: a home a block further out that can still be stood on is kept, before any pillar)
                if (h == null && !badHomes.contains(home) && besideBox(home) && standable(mc.level, home)) h = home;
                homeChecked = h != null;
                if (h != null && !h.equals(home)) { note("  home: " + h.getX() + " " + h.getY() + " " + h.getZ() + " (was " + home.getX() + " " + home.getY() + " " + home.getZ() + (standable(mc.level, home) ? "" : ", no room to stand there") + ")"); home = h; }
                else if (h == null) {
                    // a box hanging in the air: a ring cell at the floor's level Baritone digs room at or pillars up to
                    // (placing from the start); a build started from below the floor places little or nothing
                    BlockPos r = noRaise ? null : raiseHome(mc.level, homeFor(home, schem, origin), schem, origin);
                    if (r != null) {
                        if (lowHome == null) lowHome = home;
                        homeChecked = true; raise = true; home = r;
                        // the pillar needs blocks beyond what the build itself takes as temporary blocks (the builder will
                        // not start short of those): as many as the pillar is tall, plus 2, are gathered first, once,
                        // before it goes up (seen: 1-3, and 10 over a slope)
                        if (pillarSlack == 0) pillarSlack = pillarHeight(mc.level, r) + 3;
                        Map<String, Integer> carriedNow = carried(mc.player);
                        // pillar blocks: the build's temporary kind beyond its need, and scaffolding kinds the build doesn't
                        // use (a build kind such as cobblestone used up would be gathered again; one run counted its
                        // spare cobblestone, pillared with the build's dirt and came up 9 dirt short)
                        Map<String, Integer> now = withTemp(mc, carriedNow, seen(mc));
                        String kind = temp.pillarKind(goal, carriedNow, pillarSlack);
                        pillarKinds.clear();
                        int extra = mcb.gather.TempBlocks.pillarExtra(kind, now, carriedNow, pillarSlack);
                        pillarKinds.add(kind);
                        // (only the temporary kind counts as spare: Baritone pillared with dirt and left the coarse dirt
                        // that had been counted, 2 dirt under the builder's 32)
                        for (String k : THROW) if (!now.containsKey(k) && !k.equals(kind)) pillarKinds.add(k);
                        if (extra > 0 && !raiseSlack) {
                            raiseSlack = true;
                            slackAdded = extra;
                            goal.merge(kind, slackAdded, Integer::sum);
                            walkSlack.note(kind, slackAdded);
                            note("  home: no cell to stand on beside the box at its floor's level; " + extra + " more " + kind + " first, for a pillar of " + (pillarSlack - 3) + " up to " + r.getX() + " " + r.getY() + " " + r.getZ());
                            GatherWalk.cancel();   // (else it walks on to the site during the next step)
                            return OK;
                        }
                        // the pillar needs blocks: any carried scaffolding kind, even one the build uses (a block or two
                        // short is gathered again before the build starts); the next round's scaffoldRule resets this
                        List<String> ok = scaffold.pillar(pillarKinds, carried(mc.player));   // (held until the next round)
                        StringBuilder sb = new StringBuilder();
                        for (String k : ok) sb.append(' ').append(k);
                        try { GatherBaritone.throwaway(blockItems(ok)); } catch (RuntimeException | LinkageError e) { }
                        note("  home: no cell to stand on beside the box at its floor's level; going up to " + r.getX() + " " + r.getY() + " " + r.getZ() + " (pillar or dig; scaffolding:" + (sb.length() == 0 ? " none" : sb) + ")");
                    } else note("  home: no cell to stand on beside the box at its floor's level; walking to " + home.getX() + " " + home.getY() + " " + home.getZ());
                }
                if (raise) placeEarly = true;
                if (t > 0 && (homeChecked || !home.equals(before))) { GatherWalk.cancel(); GatherWalk.walkNear(home, homeChecked ? 0 : 1); }
            }
            double d = Math.sqrt(bp.distSqr(home));
            // at the site: beside home AND on its level. A bot 3D-close but standing in the bottom of the pit the last
            // block was dug from (2-3 below the build floor) is not: the build started from down there cannot reach its
            // far cells and leaves its scaffold standing in the hole.
            boolean atHome = Math.hypot(bp.getX() - home.getX(), bp.getZ() - home.getZ()) <= 2.5 && Math.abs(bp.getY() - home.getY()) <= 1
                // with a checked home: feet not below the box floor (the builder's world starts a layer down)
                && (!homeChecked || bp.getY() >= origin.getY())
                // and standing: mid-jump on a pillar the feet read a block higher than the top of the pillar (seen:
                // "home" with the pillar a block short, then short of the dirt still to go, and down for more, for ever)
                && (!homeChecked || p.onGround());
            if (t == 0) {
                placedBefore = OwnWalk.placedKinds();
                OwnWalk.newTrip();
                limit = 20 * (180 + (int) (d / 2));   // (a long trip for a block that grows far away: more time)
                best = d;
            }
            // home moved on the way: closer from here on counts (against the old home's best, a walk round to the box's other
            // side was no gain at all, and the deadline stopped it half way)
            if (!home.equals(toward)) { toward = home; best = d; }
            if (d < best - 0.5) { best = d; lastGain = t; }
            if (t > 0 && t % 100 == 0 && !atHome) note("  back to the site: " + (int) d + " blocks (best " + (int) best + "), " + (GatherWalk.walking() ? "walking" : "stopped"));
            // the deadline only stops a walk that gets nowhere: one still closing in is given more time
            if (t > limit && !atHome && t - lastGain > 20 * 60) { GatherWalk.cancel(); return "could not walk back to where it started (" + (int) d + " blocks away, y " + bp.getY() + " vs " + home.getY() + ")"; }
            // on the way back it places nothing (its temporary blocks are for the build), unless that leaves no way:
            // far from the site or well below it (a canyon, a cave) the way back needs pillars and bridges from the start
            if (t == 0) placeEarly = placeEarly || d > 64 || p.getY() < home.getY() - 8 || raise;
            // stuck below the start point (it stood on a tree top that still stands, seen 6 above the ground): the
            // scaffolding rule keeps the build's own blocks off Baritone's list, so it cannot climb; let it pillar with them
            // (whatever it uses is gathered again at the site: "short again")
            // (only right below it: a bot back from a far forest, 42 below a mountain-top start, pillared with the
            // build's dirt, ran short, gathered again, pillared again from 57 below, out of time; the one on the tree top was 1.5 out, 6 below)
            if (WalkHome.climbBelowStart(atHome, climbAll, bp.getY(), home.getY(),
                    bp.getX() - home.getX(), bp.getZ() - home.getZ(), t - lastGain)) {
                climbAll = true;
                List<String> any = scaffold.climb(THROW, carried(p));   // (held until the next round)
                if (!any.isEmpty()) {
                    note("  stuck " + (home.getY() - bp.getY()) + " below the start point: Baritone may climb with the build's own blocks");
                    try { GatherBaritone.throwaway(blockItems(any)); } catch (RuntimeException | LinkageError e) { /* nothing */ }
                    lastRepath = t;
                    GatherWalk.cancel();
                    GatherWalk.walkNear(home, 1);
                }
            }
            // a path that gets no closer for 20 s (it walked the way it came) is dropped and asked for again
            if (WalkHome.repathDue(atHome, t - lastGain, t - lastRepath)) {
                lastRepath = t;
                GatherWalk.cancel();
                // well below a home that is not a raised one, Baritone needs blocks
                // to climb (a pillar out of a dip or pit dug while gathering), but scaffoldRule keeps the build's temporary kind (32 dirt)
                // off its list: "scaffolding allowed: none", and it stood still below home until the deadline (seen: 8 away,
                // 8 below, after home moved off the raised cell; and 18 away, 18 below, after "not pillaring again").
                // So once it gets no closer while 3+ below home, the carried temporary / scaffolding kinds may be put down (as the raised
                // home's pillar does); a block or two short is gathered again before the build starts.
                // (WalkHome) far from home it waits for a second re-path: on a long way back the straight-line distance stops improving
                // on a detour, and the build's dirt went into pillars 52 below a mountain-top home (5 of 11 runs short, no dirt up
                // there, timeout; a passing run sat 21 s at that spot and walked home without blocks)
                if (WalkHome.climbBelowHome(climbBlocks, raise, bp.getY(), home.getY(), d, t - lastGain)) {
                    climbBlocks = true;
                    Set<String> kinds = WalkHome.climbKinds(mcbc.GatherBridge.tempKinds(schem), THROW.toArray(new String[0]));
                    List<String> ok = scaffold.climb(kinds, carried(mc.player));
                    StringBuilder sb = new StringBuilder();
                    for (String k : ok) sb.append(' ').append(k);
                    if (!ok.isEmpty()) {
                        try { GatherBaritone.throwaway(blockItems(ok)); } catch (RuntimeException | LinkageError e) { }
                        note("  home: " + (home.getY() - bp.getY()) + " below home and no closer; climbing allowed with" + sb);
                    }
                }
                // a checked home Baritone can't get onto from close by (it gave the path up every 2 s
                // for 3 minutes one block away): the next standable cell instead
                if (homeChecked && !raise && d < 4) {
                    badHomes.add(home);
                    BlockPos h2 = standHome(mc.level, home, schem, origin, badHomes);
                    if (h2 != null) { note("  home: " + h2.getX() + " " + h2.getY() + " " + h2.getZ() + " (no way onto " + home.getX() + " " + home.getY() + " " + home.getZ() + ")"); home = h2; }
                }
                GatherWalk.walkNear(home, homeChecked ? 0 : 1);
            } else if (t == 0 || (!GatherWalk.walking() && !atHome && t % 40 == 0)) GatherWalk.walkNear(home, homeChecked ? 0 : 1);
            t++;
            if (atHome) {
                if (OwnWalk.passingGate() && gateWait++ < 100) return null;   // (home beside a door: through it and the door closed first)
                GatherWalk.cancel();
                // The builder takes over only from a bot standing still with Baritone stopped. Baritone does not cancel a
                // movement that is unsafe to cut short (a pillar jump, a parkour step): it finishes it, steering and
                // turning the head for several more ticks. Handed over in that window, the builder paused "you turned the
                // view" (Baritone's turn) or started in mid-jump on top of a 1x1 pillar and
                // stepped off it, "paused: falling". Seen on stock and headless clients alike.
                // off a pillar: 10 still ticks, else 3.
                if (!p.onGround() || GatherWalk.pathing()) {
                    settle = 0;
                    if (++settleWait < 20 * 10) return null;   // never stalls the run: after 10 s it hands over anyway
                } else if (settle++ < (raise ? 10 : 3)) return null;
                // anything used up on the way (or lost) is gathered again first
                Plan again = plan(mc);
                if (!lost(again).isEmpty()) { cannot.putAll(lost(again)); return "has everything it can get, but can't get " + cannotText(); }
                if (!again.done()) {
                    // after going up to a raised home, the blocks of its own pillar are not gathered
                    // again: the nearest dirt is the pillar itself, and the bot went down and up for ever
                    if (mcb.gather.Arrival.withinSlack(walkSlack, again)) note("short " + again.steps() + " of the goal, all of it extra for the way home: building");
                    else {
                        // the way home took these blocks: gather as many more on top, or the next way home takes them again, for ever
                        Map<String, Integer> took = OwnWalk.placedKinds();
                        for (var e : placedBefore.entrySet()) took.merge(e.getKey(), -e.getValue(), Integer::sum);
                        for (var e : mcb.gather.Arrival.raise(walkSlack, again, took).entrySet()) {
                            goal.merge(e.getKey(), e.getValue(), Integer::sum);
                            note("  the way home took " + took.get(e.getKey().replace("minecraft:", "")) + " " + e.getKey() + ": " + e.getValue() + " more on top");
                        }
                        // a pillar home that keeps coming back short is given up after 2 rounds (the old home then:
                        // a failure that ends, not a loop)
                        if (raise && ++raiseShort >= 2) { noRaise = true; raise = false; home = lowHome; note("  home: the pillar came back short twice; not pillaring again"); }
                        else if (noRaise && ++raiseShort >= 4) return "comes up to the build site short every time (the way up takes the blocks): " + again.steps();
                        note("short again at the build site: gathering more"); return OK;
                    }
                }
                listPlaced(mc);
                buildGuard = BaseGuard.active();
                BaseGuard.clear();
                if (saved != null) { saved.restore(); saved = null; }
                String r = GatherBridge.startBuild(mc, name, schem, origin, personal, tempLeast);
                if (r != null) return "gathered everything, but the build did not start: " + r;
                buildStartMs = System.currentTimeMillis();
                buildStartGame = mcbc.GameTime.ms();
                state = State.BUILDING;
                phase = "building";
                note("gathered in " + secs(buildStartMs - startMs) + "; building");
                note("  build start: bot y " + bp.getY() + ", box floor y " + origin.getY());
                say("gathered everything for " + name + " in " + secs(buildStartMs - startMs) + "; building");
                return BUILD;
            }
            return null;
        }

        @Override void stop(Minecraft mc) { GatherWalk.cancel(); }

        /** On the way back it places nothing (its temporary blocks are for the build), unless that leaves no way. */
        @Override boolean placeOk() { return t >= 20 * 30 || placeEarly; }

        @Override boolean wayOut() { return true; }

        /** Once the walk back has to climb (a raised home, or one of the climb rules fired), it may put its
         *  temporary blocks down in the base too, within the build box's margin; the base guard refuses them elsewhere. */
        @Override boolean placeInBase() { return raise || climbAll || climbBlocks; }

        @Override public String toString() { return "walking back to the build"; }
    }

    // ----------------------------------------------------------------------------------------------------- the hands

    /** The nearest station of this kind within r (a furnace in the base is the player's own: never used). */
    /** Stations the run could not walk to: findStation passes them by. */
    final java.util.Set<BlockPos> unreachable = new java.util.HashSet<>();

    /** Stations gathering put down in this world (also an earlier run: one stopped while smelting finds its furnace again). */
    static final java.util.Set<BlockPos> placedStations = new java.util.HashSet<>();
    private static java.lang.ref.WeakReference<Object> stationWorld = new java.lang.ref.WeakReference<>(null);

    BlockPos findStation(Minecraft mc, Block b, int r) {
        if (stationWorld.get() != mc.level) { stationWorld = new java.lang.ref.WeakReference<>(mc.level); placedStations.clear(); }
        BlockPos p = mc.player.blockPosition();
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-r, -8, -r), p.offset(r, 8, r))) {
            if (!mc.level.getBlockState(q).is(b) || unreachable.contains(q)) continue;
            if (b != Blocks.CRAFTING_TABLE && storage != null && storage.inBase(q.getX(), q.getZ(), 0) && !placedStations.contains(q)) continue;
            double d = q.distSqr(p);
            if (d < bd) { bd = d; best = q.immutable(); }
        }
        return best;
    }

    /**
     * A free cell next to the player, on solid ground, out of the player's way and out of the build box; in the base
     * only beside the build box. {@code lone}: no chest beside it (so a chest put there stays a single chest).
     */
    BlockPos placeSpot(Minecraft mc, boolean lone) {
        LocalPlayer p = mc.player;
        BlockPos feet = p.blockPosition();
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        // (up to 2 above the feet: from the bottom of a 2-deep pit, e.g. where a log was dug out, the rim is in reach)
        for (int dy = -1; dy <= 2; dy++) for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            BlockPos c = feet.offset(dx, dy, dz);
            if (Math.abs(dx) <= 0 && Math.abs(dz) <= 0) continue;
            if (p.getBoundingBox().inflate(0.05).intersects(new net.minecraft.world.phys.AABB(c))) continue;
            BlockState s = mc.level.getBlockState(c);
            // (not only literal air: short grass, flowers, a snow layer, leaf litter ... the station goes in their place;
            // water too: a block put there replaces it; a start can be a swamp with water all round)
            if (!(s.isAir() || replaceable(s) || s.getBlock() == net.minecraft.world.level.block.Blocks.WATER) || badSpots.contains(c)) continue;
            BlockPos below = c.below();
            if (!standOn(mc, below)) continue;
            if (GatherBridge.inBox(schem, origin, c, 1)) continue;
            // in the base: only right by the build box and under the open sky (never in a house)
            if (storage != null && storage.inBase(c.getX(), c.getZ(), 0) && !(GatherBridge.inBox(schem, origin, c, 3) && mc.level.canSeeSky(c))) continue;
            if (lone) {
                boolean chestBeside = false;
                for (Direction dir : Direction.Plane.HORIZONTAL) if (mc.level.getBlockState(c.relative(dir)).getBlock() instanceof ChestBlock) chestBeside = true;
                if (chestBeside) continue;
            }
            Vec3 hit = Vec3.atCenterOf(below).add(0, 0.5, 0);
            double d = p.getEyePosition().distanceTo(hit);
            if (d > 4.2) continue;
            if (d < bd) { bd = d; best = c; }
        }
        return best;
    }

    /** (0.9.9) The cell the player stands in, when a station could go there from a jump: standing on a block with a sturdy top, room
     *  to jump (the two cells above clear, no fluid), outside the build box and the base. Null: no. */
    BlockPos jumpBase(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!p.onGround() || p.isInWater()) return null;
        BlockPos f = p.blockPosition();
        if (!standOn(mc, f.below()) || badSpots.contains(f)) return null;
        for (int d = 1; d <= 2; d++) {
            BlockState s = mc.level.getBlockState(f.above(d));
            if (!s.getFluidState().isEmpty() || !s.getCollisionShape(mc.level, f.above(d)).isEmpty()) return null;
        }
        if (GatherBridge.inBox(schem, origin, f, 1)) return null;
        if (storage != null && storage.inBase(f.getX(), f.getZ(), 0)) return null;
        return f.immutable();
    }

    /** A cell a block can be put into in place of what is there (no fluid; a snow layer only when it is one layer high,
     *  as BlockItem's own check has it). */
    static boolean replaceable(BlockState s) {
        if (!s.canBeReplaced() || !s.getFluidState().isEmpty()) return false;
        return !(s.getBlock() instanceof net.minecraft.world.level.block.SnowLayerBlock) || s.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS) == 1;
    }

    /** A right click on this block opens its screen (a crafting table, a furnace, a chest ...) and puts nothing on it: a
     *  furnace "did not go down" on the table beside it, the table's screen came up instead (146 of 146 recorded). */
    static boolean opens(Minecraft mc, BlockPos p) {
        BlockState s = mc.level.getBlockState(p);
        return s.getMenuProvider(mc.level, p) != null || s.getBlock() instanceof net.minecraft.world.level.block.EnderChestBlock;
    }

    /** A block a station can be put on: a sturdy top, or any full block that is not itself replaced (leaves); never one the
     *  click opens. */
    static boolean standOn(Minecraft mc, BlockPos below) {
        BlockState b = mc.level.getBlockState(below);
        if (opens(mc, below)) return false;
        return b.isFaceSturdy(mc.level, below, Direction.UP) || b.blocksMotion() && !b.canBeReplaced() && b.getFluidState().isEmpty();
    }

    /**
     * When placeSpot finds nothing: a block beside the player (feet level first, then head level) that breaks quickly and
     * leaves a cell a station can go into - on a block it can stand on, no fluid next to it, nothing that falls in from
     * above, not in or by the build box, not in the base, no block entity (a chest). The softest first. Null: none.
     */
    BlockPos digSpot(Minecraft mc) {
        LocalPlayer p = mc.player;
        BlockPos feet = p.blockPosition();
        BlockPos best = null;
        float bh = Float.MAX_VALUE;
        for (int dy = 0; dy <= 1; dy++) for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos c = feet.relative(dir).above(dy);
            if (badSpots.contains(c) || GatherBridge.inBox(schem, origin, c, 1)) continue;
            if (storage != null && storage.inBase(c.getX(), c.getZ(), 0)) continue;
            if (p.getBoundingBox().inflate(0.05).intersects(new net.minecraft.world.phys.AABB(c))) continue;
            BlockState s = mc.level.getBlockState(c);
            if (s.isAir() || !s.getFluidState().isEmpty() || s.hasBlockEntity()) continue;
            if (!GatherBridge.natural(s) && !s.is(net.minecraft.tags.BlockTags.LOGS)) continue;   // the ground or a trunk, never a wall, a bed or a door
            float h = s.getDestroySpeed(mc.level, c);
            if (h < 0 || h > 3.0f) continue;
            if (!standOn(mc, c.below())) continue;
            if (mc.level.getBlockState(c.above()).getBlock() instanceof net.minecraft.world.level.block.FallingBlock) continue;
            boolean wet = false;
            for (Direction d : Direction.values()) if (!mc.level.getFluidState(c.relative(d)).isEmpty()) wet = true;
            if (wet) continue;
            if (!inReach(p, c)) continue;
            float k = h + dy * 0.01f;
            if (k < bh) { bh = k; best = c; }
        }
        return best;
    }

    /** The carried item that breaks the block fastest into the main hand (when one beats the bare hand). */
    static void holdBestTool(Minecraft mc, BlockState s) {
        Inventory inv = mc.player.getInventory();
        float best = 1.0f;
        for (int i = 0; i < 36; i++) best = Math.max(best, inv.getItem(i).getDestroySpeed(s));
        if (best <= 1.0f) return;
        final float b = best;
        hold(mc, st -> st.getDestroySpeed(s) >= b);
    }

    static void lookAt(LocalPlayer p, Vec3 hit) {
        Vec3 eye = p.getEyePosition();
        double dx = hit.x - eye.x, dy = hit.y - eye.y, dz = hit.z - eye.z;
        p.setYRot(Mth.wrapDegrees((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90f));
        p.setXRot(Mth.clamp((float) (-(Mth.atan2(dy, Math.sqrt(dx * dx + dz * dz)) * Mth.RAD_TO_DEG)), -90f, 90f));
    }

    static boolean inReach(LocalPlayer p, BlockPos pos) {
        return p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) <= 4.2 * 4.2;
    }

    static Direction facing(LocalPlayer p, BlockPos pos) {
        Vec3 eye = p.getEyePosition();
        if (eye.y > pos.getY() + 1.0) return Direction.UP;
        double dx = eye.x - (pos.getX() + 0.5), dz = eye.z - (pos.getZ() + 0.5);
        if (Math.abs(dx) > Math.abs(dz)) return dx > 0 ? Direction.EAST : Direction.WEST;
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    static void useOn(Minecraft mc, BlockPos pos, Direction face) {
        LocalPlayer p = mc.player;
        Vec3 hit = Vec3.atCenterOf(pos).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        Vec3 eye = p.getEyePosition();
        double dx = hit.x - eye.x, dy = hit.y - eye.y, dz = hit.z - eye.z;
        p.setYRot(Mth.wrapDegrees((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90f));
        p.setXRot(Mth.clamp((float) (-(Mth.atan2(dy, Math.sqrt(dx * dx + dz * dz)) * Mth.RAD_TO_DEG)), -90f, 90f));
        var result = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, pos, false));
        if (result.consumesAction()) p.swing(InteractionHand.MAIN_HAND);
    }

    /** The item in the main hand: picked on the hotbar, or swapped there from the inventory. */
    static boolean hold(Minecraft mc, java.util.function.Predicate<ItemStack> match) {
        LocalPlayer p = mc.player;
        Inventory inv = p.getInventory();
        if (!inv.getSelectedItem().isEmpty() && match.test(inv.getSelectedItem())) return true;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || !match.test(s)) continue;
            if (i < 9) { inv.setSelectedSlot(i); return true; }
            if (p.containerMenu != p.inventoryMenu) return false;
            mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, i, inv.getSelectedSlot(), ContainerInput.SWAP, p);
            return match.test(inv.getSelectedItem());
        }
        return false;
    }

    /** A tool the gather needs onto the hotbar (Baritone picks the best tool on the hotbar). */
    /** Whether one of {@code tools} (item ids) is in the inventory (the hotbar, the main slots or the off hand). */
    static boolean carriesAny(LocalPlayer p, List<String> tools) {
        Inventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) { ItemStack s = inv.getItem(i); if (!s.isEmpty() && tools.contains(GameFacts.id(s.getItem()))) return true; }
        ItemStack off = p.getOffhandItem();
        return !off.isEmpty() && tools.contains(GameFacts.id(off.getItem()));
    }

    static void toolToHotbar(Minecraft mc, List<String> tools) {
        if (tools.isEmpty()) return;
        LocalPlayer p = mc.player;
        Inventory inv = p.getInventory();
        Set<Item> items = new HashSet<>();
        for (String t : tools) items.add(GameFacts.item(t));
        for (int i = 0; i < 9; i++) if (items.contains(inv.getItem(i).getItem())) return;
        for (int i = 9; i < 36; i++) {
            if (!items.contains(inv.getItem(i).getItem())) continue;
            if (p.containerMenu != p.inventoryMenu) return;
            mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, i, 8, ContainerInput.SWAP, p);
            return;
        }
    }

    static void click(Minecraft mc, AbstractContainerMenu menu, int slot, int button, ContainerInput type) {
        mc.gameMode.handleContainerInput(menu.containerId, slot, button, type, mc.player);
    }

    /** The recipe's ingredients on a gw x gw grid (row-major), or null if it doesn't fit. */
    static List<Optional<Ingredient>> layout(net.minecraft.world.item.crafting.Recipe<?> r, int gw) {
        List<Optional<Ingredient>> cells = new ArrayList<>();
        for (int i = 0; i < gw * gw; i++) cells.add(Optional.empty());
        if (r instanceof ShapedRecipe s) {
            if (s.getWidth() > gw || s.getHeight() > gw) return null;
            var ing = s.getIngredients();
            for (int y = 0; y < s.getHeight(); y++) for (int x = 0; x < s.getWidth(); x++) cells.set(y * gw + x, ing.get(y * s.getWidth() + x));
            return cells;
        }
        if (r instanceof ShapelessRecipe s) {
            try {
                List<Ingredient> ing = GameFacts.ingredients(s);
                if (ing.size() > gw * gw) return null;
                for (int i = 0; i < ing.size(); i++) cells.set(i, Optional.of(ing.get(i)));
                return cells;
            } catch (ReflectiveOperationException e) {
                return null;
            }
        }
        return null;
    }

    /** A furnace whose shift-clicks leave that many items in each slot: what lay in one that is not the run's own before it came. */
    private record Leaving(Clicks in, int[] leave) implements MenuWork.Menu {
        @Override public int size() { return in.size(); }
        @Override public boolean own(int slot) { return in.own(slot); }
        @Override public int count(int slot) { return in.count(slot); }
        @Override public String id(int slot) { return in.id(slot); }
        @Override public int max(int slot) { return in.max(slot); }
        @Override public int carried() { return in.carried(); }
        @Override public boolean lit() { return in.lit(); }
        @Override public void left(int slot) { in.left(slot); }
        @Override public void right(int slot) { in.right(slot); }
        @Override public void quickMove(int slot) {
            int k = in.count(slot) - (slot < leave.length ? leave[slot] : 0);
            if (k > 0) Chests.move(in.mc, in.menu, slot, slot + 1, 3, in.menu.slots.size(), in.menu.getSlot(slot).getItem().getItem(), k);
        }
    }

    /** An open menu as {@link MenuWork} clicks it. */
    private record Clicks(Minecraft mc, AbstractContainerMenu menu) implements MenuWork.Menu {
        @Override public int size() { return menu.slots.size(); }
        @Override public boolean own(int i) { Slot s = menu.slots.get(i); return s.container == mc.player.getInventory() && s.getContainerSlot() < 36; }
        @Override public int count(int i) { return menu.slots.get(i).getItem().getCount(); }
        @Override public String id(int i) { ItemStack s = menu.slots.get(i).getItem(); return s.isEmpty() ? null : GameFacts.id(s.getItem()); }
        @Override public int max(int i) { return menu.slots.get(i).getItem().getMaxStackSize(); }
        @Override public int carried() { return menu.getCarried().getCount(); }
        @Override public boolean lit() { return menu instanceof AbstractFurnaceMenu f && f.isLit(); }
        @Override public void left(int i) { click(mc, menu, i, 0, ContainerInput.PICKUP); }
        @Override public void right(int i) { click(mc, menu, i, 1, ContainerInput.PICKUP); }
        @Override public void quickMove(int i) { click(mc, menu, i, 0, ContainerInput.QUICK_MOVE); }
    }

    /** Anything left in the grid back to the inventory. */
    static void clearGrid(Minecraft mc, AbstractContainerMenu menu, int gw) {
        for (int i = 1; i <= gw * gw; i++) if (!menu.getSlot(i).getItem().isEmpty()) click(mc, menu, i, 0, ContainerInput.QUICK_MOVE);
        if (!menu.getCarried().isEmpty()) {
            for (int i = gw * gw + 1; i < menu.slots.size(); i++) {
                Slot s = menu.slots.get(i);
                if (s.container == mc.player.getInventory() && s.getContainerSlot() < 36 && s.getItem().isEmpty()) { click(mc, menu, i, 0, ContainerInput.PICKUP); break; }
            }
        }
    }
}
