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
import mcb.gather.CellBuilder;
import mcb.gather.ObsidianMaker;
import mcb.gather.PortalPlan;
import mcb.gather.DigSpeeds;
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
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.Minecraft;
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
    /** What the preview says about grass cells built with dirt, or null. */
    public String grassText;
    /** What can't be had and is left out of the build, as the player was shown. */
    public GatherBridge.Gaps gaps = new GatherBridge.Gaps();
    /** (-Dmcbc.concrete=on) A colour it cannot get while it runs goes to {@link #gaps}: out of the goal, not built, and named with the rest. */
    boolean concrete = mcb.gather.Concrete.ON;
    /** What the player carried at the start that the build does not use: the builder never puts it in a chest. */
    final java.util.Set<Integer> personal = new java.util.HashSet<>();
    final Map<String, String> cannot;
    final GameFacts facts;
    /** The base's storage and the supply containers; null when the base is not used (baseRadius 0). */
    Storage storage;
    /** Bulk gathering ({@link Bulk}), for builds whose material is more than one load; else null. */
    Bulk bulk;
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

    /** What Baritone must not break on its way; with bulk gathering also shulker boxes (one of its own stands in the world at times). */
    private List<Block> keep() {
        if (bulk == null || !ShulkerCache.on) return KEEP;
        List<Block> all = new ArrayList<>(KEEP);
        net.minecraft.core.registries.BuiltInRegistries.BLOCK.forEach(b -> { if (b instanceof net.minecraft.world.level.block.ShulkerBoxBlock) all.add(b); });
        return all;
    }
    private final OwnerKeys ownerKeys = new OwnerKeys();
    private Action action;
    /** Cells where a station would not go down (blocked for a reason it can't see). */
    final Set<BlockPos> badSpots = new HashSet<>();
    private int sameFailures;
    private String lastFailure;
    private int deadT;
    /** The recovery rules and reports (-Dmcbc.recover); null when switched off. */
    private Recover recover;
    private boolean recoverRead;
    /** The next walk home may dig and place from the start (recovery: the walk that placed nothing failed). */
    private boolean digHome;
    /** While set, the run first gets these (the chests for the build site) and puts them down there. */
    Map<String, Integer> depotGoal;
    boolean noDepot;
    private boolean hauled, wentToSite;
    /** The site's chests took all they can: a trip ended with something left over. */
    private boolean siteFull;
    /** -Dmcbc.depotMore=on: the chests of the site are placed from other spots too, and what they can't take the builder fetches itself. */
    private static final boolean DEPOT_GATHER = !"off".equalsIgnoreCase(System.getProperty("mcbc.depotGather", "on"));
    private static final boolean DEPOT_MORE = !"off".equalsIgnoreCase(System.getProperty("mcbc.depotMore", "on"));
    /** Items taken out of storage and items left in the site's chest, for the report. */
    final Map<String, Integer> taken = new LinkedHashMap<>(), left = new LinkedHashMap<>();
    int trips, escapes;
    /** The temporary blocks the builder asks for before it starts: fewer only after dirt could not be got. */
    private int tempLeast;
    /** Containers clicked and given up that may still open. */
    private int lateMenus;
    /** What a load for the site's chest took and has not left there yet: kept when the load is interrupted (a pause, lava). */
    final Map<Item, Integer> load = new LinkedHashMap<>();
    /** For a survey run: what to do with the plan once every container has been looked into. */
    private Runnable afterSurvey;

    GatherRun(String name, Schem schem, BlockPos origin, BlockPos home, Map<String, Integer> goal, Map<String, String> cannot, GameFacts facts, Storage storage) {
        this.name = name; this.schem = schem; this.origin = origin; this.home = home; this.goal = goal; this.cannot = cannot; this.facts = facts; this.storage = storage; this.tempLeast = GatherBridge.tempCount(schem);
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
        // (with a survey a named container the build can't use from here is one to carry from; without one nobody would)
        java.util.Set<BlockPos> feeds = storage == null ? new java.util.HashSet<>(mcbc.McbcBridge.supplies()) : GatherBridge.feeds(mc, name, schem, origin);
        String refused = GatherBridge.layoutProblem(mc, name, schem, origin, feeds);
        if (refused == null) refused = farmProblem(schem, origin);
        if (refused != null) return new Preview(null, null, refused);
        if (storage != null) addSupplies(mc, storage, feeds::contains);   // (first: what is off the list by now is not there for the goal either)
        BlockPos home = standable(mc.level, homeFor(mc.player.blockPosition(), schem, origin), schem, origin);
        GatherBridge.Gaps gaps = new GatherBridge.Gaps();
        for (int round = 0; ; round++) {
            Map<String, Integer> goal = new LinkedHashMap<>();
            GatherBridge.Goal wanted = GatherBridge.goal(mc, schem, origin, storage == null, storage, gaps);
            for (var e : wanted.items().entrySet()) goal.merge(GameFacts.id(e.getKey()), e.getValue(), Integer::sum);
            GatherRun run = new GatherRun(name, schem, origin, home, goal, new LinkedHashMap<>(), facts, storage);
            run.leftOut = wanted.leftOut();
            run.gaps = gaps;
            run.grassText = wanted.grass();
            Plan plan = run.plan(mc);
            // (what only the Nether has, the build sets out for itself)
            if (!plan.cannot().isEmpty() && facts.netherPlanner != null && GameFacts.netherForBuilds()) {
                run.toNether = true;
                Plan with = run.plan(mc);
                boolean trip = with.steps().stream().anyMatch(s -> s instanceof Step.Trip);
                if (trip && mc.level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL && mc.level.dimension() == net.minecraft.world.level.Level.OVERWORLD) plan = with;
                else {
                    run.toNether = false;
                    if (trip) for (Step s : with.steps()) if (s instanceof Step.Trip t) for (String k : t.items().keySet())
                        gaps.why().put(GameFacts.item(k), "a trip to the Nether would get it, and it goes there in peaceful worlds only so far (/difficulty peaceful)");
                }
            }
            Storage.Held held = storage == null ? null : storage.held();
            Map<String, Integer> rods = mcb.gather.BlazeRods.need(facts.withRods, goal, plan.cannot().keySet(), carried(mc.player), held == null ? Map.of() : held.all());
            boolean peaceful = !rods.isEmpty() && mc.level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL;   // (said before the start; the bot never changes it)
            if (!plan.cannot().isEmpty() && !GatherBridge.gapsMode().equals("no") && round < 6 + gaps.noFiller().size()) {
                // (what leans on a gap goes with it, so the bill is made again without both; that may even free material for another)
                mcb.gather.Gaps.Fit f = mcb.gather.Gaps.fit(goal, run.planner(mc), k -> wanted.build().contains(GameFacts.item(k)));
                if (!f.gaps().isEmpty()) {
                    f.gaps().forEach((k, n) -> {
                        if (wanted.fillers().contains(GameFacts.item(k))) { gaps.noFiller().add(GameFacts.item(k)); return; }   // (the next cheap item in its place)
                        gaps.items().merge(GameFacts.item(k), n, Integer::sum); gaps.why().putIfAbsent(GameFacts.item(k), rods.containsKey(k) ? mcb.gather.BlazeRods.why(rods.get(k), peaceful) : f.why().get(k)); });
                    continue;
                }
            }
            if (!GameFacts.obsidianForBuilds()) gaps.why().computeIfPresent(Items.OBSIDIAN, (k, v) -> "making it on a lava pool is switched off (-Dmcbc.obsidian=false)");
            if (!gaps.items().isEmpty() && wanted.build().isEmpty() && !wanted.tools()) return new Preview(null, null, "nothing of it can be built: " + run.leftOut);
            run.cannot.putAll(plan.cannot());
            if (!run.toNether) for (var e : gaps.why().entrySet()) if (e.getValue().startsWith("a trip to the Nether")) run.cannot.computeIfPresent(GameFacts.id(e.getKey()), (k, v) -> e.getValue());
            rods.forEach((item, n) -> run.cannot.put(item, mcb.gather.BlazeRods.why(n, peaceful)));
            if (!GameFacts.obsidianForBuilds()) run.cannot.computeIfPresent(Planner.OBSIDIAN, (k, v) -> "making it on a lava pool is switched off (-Dmcbc.obsidian=false)");
            return new Preview(run, plan, null);
        }
    }

    /**
     * Why a run may not build here: the box would take in a farm or what is kept round it, and the builder is not held back by the
     * guard. Null: it is clear of them all.
     */
    public static String farmProblem(Schem schem, BlockPos origin) {
        for (mcb.gather.Farm f : FarmStore.here())
            if (f.kept().overlaps(origin.getX(), origin.getY(), origin.getZ(), schem.sx, schem.sy, schem.sz))
                return "the build box overlaps the farm " + f.name() + " (" + f.boxText() + ", and the " + mcb.gather.Farm.KEEP_SIDE + " blocks round and "
                    + mcb.gather.Farm.KEEP_BELOW + " below it that are kept): build elsewhere, or /mcbc farm remove " + f.name();
        return null;
    }

    private static final String NOT_YET = "a supply container not looked into yet";
    /** What comes after a run that gets things for something else than a build (null = a build); it says why it could not start. */
    private java.util.function.Supplier<String> then;
    /** In the Nether, for a {@link NetherRun}: what it minds there, and who takes over when it is over, however it ends (told why, or null with everything had).
     *  Null in the overworld. */
    private NetherWatch watch;
    private java.util.function.Consumer<String> back;

    /** Gets these items from the world (no storage is used), then starts {@code then}. Null, or why it can't. */
    static String kit(Minecraft mc, String name, Map<String, Integer> goal, java.util.function.Supplier<String> then) {
        String u = unable(mc);
        if (u != null) return u;
        String[] why = new String[1];
        GameFacts facts = GameFacts.read(mc, why, true);
        if (facts == null) return why[0];
        BlockPos at = mc.player.blockPosition();
        if (mcbc.GatherConfig.baseRadius > 0) {   // (it has no guard for a base: it would dig up the house for its cobblestone)
            Storage st = Storage.find(mc, at, mcbc.GatherConfig.baseRadius);
            st.setBase(mcbc.GatherConfig.baseMargin);
            if (st.hasBase) return "there are containers within " + mcbc.GatherConfig.baseRadius + " blocks (a base?), and getting the kit does not keep off a base yet: carry the kit, start farther away, or /mcbc base 0";
        }
        GatherRun run = new GatherRun(name, new Schem(1, 1, 1, new char[1]), at, at, goal, new LinkedHashMap<>(), facts, null);
        run.then = then;
        Plan plan = run.plan(mc);
        if (!plan.cannot().isEmpty()) return "can't get " + plan.cannot();
        run.start(mc);
        return null;
    }

    /**
     * Gets {@code n} of {@code item} from the Nether round the player, minding {@code watch}; {@code back} is told when it is over, before anything else moves the player.
     * Null, or why it can't.
     */
    static String nether(Minecraft mc, Map<String, Integer> wants, NetherWatch watch, java.util.function.Consumer<String> back) {
        String[] why = new String[1];
        GameFacts facts = GameFacts.nether(mc, why);
        if (facts == null) return why[0];
        BlockPos at = mc.player.blockPosition();
        GatherRun run = new GatherRun("nether-" + String.join("-", wants.keySet()), new Schem(1, 1, 1, new char[1]), at, at, new LinkedHashMap<>(wants), new LinkedHashMap<>(), facts, null);
        run.watch = watch;
        run.back = back;
        run.then = () -> { back.accept(null); return null; };
        Plan plan = run.plan(mc);
        if (!plan.cannot().isEmpty()) return "can't get " + plan.cannot();
        run.start(mc);
        return null;
    }

    /** Before setting out: why a run in the Nether would not get {@code n} of the item, or null. */
    static String netherUnable(Minecraft mc, String item, int n) {
        String u = unable(mc);
        if (u != null) return u;
        String[] why = new String[1];
        GameFacts facts = GameFacts.nether(mc, why);
        if (facts == null) return why[0];
        Plan plan = facts.planner.plan(Map.of(item, n), Map.of("stone_pickaxe", 1), Set.of(), null);
        return plan.cannot().isEmpty() ? null : "can't get " + plan.cannot();
    }

    /** The registered supply containers the survey did not open: their contents as far as this client knows them. {@code feeds}: which of them
     *  the build itself can fetch from; the run takes what it needs out of the others and carries it to the site. */
    static void addSupplies(Minecraft mc, Storage st, java.util.function.Predicate<BlockPos> feeds) {
        List<BlockPos> listed = mcbc.McbcPort.supplies();
        // (the bot's own chest of another site, beyond what the survey looks at: nothing is fetched from that far)
        listed.removeIf(p -> mcbc.SupplyBook.isOwn(p) && p.distSqr(st.center) > (double) st.radius * st.radius);
        // (a survey is used again for 5 minutes) what is off the supply list by now covers nothing of the goal, and is left alone
        for (Storage.Box b : st.boxes) if (listed.stream().noneMatch(b::at)) {
            if (b.supply) b.supply = b.depot = false;
            if (b.named && !b.natural) b.given = b.named = Storage.takeAll();
        }
        st.boxes.removeIf(b -> !b.supply && b.pos.distSqr(st.center) > (double) st.radius * st.radius);
        for (BlockPos p : listed) {
            Storage.Box b = st.box(p);
            mcbc.SupplyStock.Seen last = mcbc.SupplyStock.lastSeen(p);
            Map<Item, Integer> seen = last == null ? null : last.plain();
            if (b != null) {
                b.given = b.named = true;
                b.supply = feeds.test(p);
                if (b.read && last != null && last.atMs() > b.atMs) { b.set(seen); b.atMs = last.atMs(); }   // (opened again since, by the player or the builder)
                // (added here when the plan was shown, not known then: the client may have seen into it since. One the survey gave up on stays out)
                else if (!b.read && last != null && NOT_YET.equals(b.skipped)) { b.set(seen); b.read = true; b.skipped = null; b.atMs = last.atMs(); }
                continue;
            }
            String kind = Storage.kind(mc.level.getBlockState(p));
            if (kind == null) continue;
            b = new Storage.Box(p, mcbc.McbcPort.otherHalf(p), kind);
            b.named = true;
            b.supply = feeds.test(p);
            if (!b.supply) b.skipped = "the build can't fetch from it there, and it is outside the " + st.radius + " blocks looked at";
            else if (seen != null) { b.items.putAll(seen); b.read = true; }
            else b.skipped = NOT_YET;
            st.boxes.add(b);
        }
    }

    static void addSupplies(Minecraft mc, Storage st) { addSupplies(mc, st, p -> true); }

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
        run.ownerKeys.remember(mc);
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
        mcbc.Care.forget();
        OwnWalk.resetPlaced();
        OwnWalk.resetFlee();
        OwnWalk.footingFloors = Map.of();
        OwnWalk.homeward = false;
        if (startMs == 0 || tripBefore == null) startMs = System.currentTimeMillis();
        startGame = mcbc.GameTime.ms();
        mcbc.ClientRate.runStarts();
        mcbc.record.Recorder.gatherStart(mc, name, new int[] {origin.getX(), origin.getY(), origin.getZ()}, new int[] {schem.sx, schem.sy, schem.sz}, goal);
        if (then == null && watch == null) bulk = Bulk.maybe(mc, this);   // (builds only: a kit or a nether run has no site to fill)
        saved = GatherBaritone.Saved.apply(keep());
        if (watch != null) GatherBaritone.explore(false);   // (it would go looking past the leash)
        guardUp();
        ownerKeys.remember(mc);
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && !goal.containsKey(GameFacts.id(s.getItem()))) personal.add(net.minecraft.world.item.Item.getId(s.getItem()));
        }
        say("gathering for " + name + ": " + goalText() + (cannot.isEmpty() ? "" : "; can't get yet: " + cannotText())
            + (watch != null ? ". Any movement key or /mcbc stop ends it." : ". Press any movement key or Esc to pause; /mcbc stop ends it."));
        // (before it goes, the list of what it will make or fetch the dangerous way; it does not wait for an answer)
        if (then == null && watch == null) {
            String special = mcb.gather.Special.text(ahead(mc).steps());
            if (special != null) { say(special); note(special); }
        }
    }

    /** The base guard for the run: nothing broken in the base, nothing placed there but beside the build box. */
    private void guardUp() {
        if (storage == null) {   // (no base, but named farms: a guard of their boxes alone)
            if (!FarmStore.here().isEmpty()) BaseGuard.set(new BaseGuard(0, 0, -1, -1, false, null, null));
            return;
        }
        storage.setBase(mcbc.GatherConfig.baseMargin);
        chests = storage.chestGuard();
        noteZoneBlocks(Minecraft.getInstance());
        if (chests.zoneCount() > 0) McbcMod.event("chest guard: " + chests.zoneCount() + " container(s) not reached and built round: nothing built is broken and nothing put down within "
            + mcb.gather.ChestGuard.SIDE + " of each, " + mcb.gather.ChestGuard.BELOW + " below to " + mcb.gather.ChestGuard.ABOVE + " above");
        if (!storage.hasBase && chests.isEmpty()) {
            if (!FarmStore.here().isEmpty()) BaseGuard.set(new BaseGuard(0, 0, -1, -1, false, null, null));
            return;
        }
        BlockPos a = origin.offset(-3, -4, -3), b = origin.offset(schem.sx + 2, schem.sy + 3, schem.sz + 2);
        boolean base = storage.hasBase;
        BaseGuard g = new BaseGuard(base ? storage.x0 : 0, base ? storage.z0 : 0, base ? storage.x1 : -1, base ? storage.z1 : -1, false, a, b);
        if (base) { g.yLo = storage.yLo; g.yHi = storage.yHi; }
        g.chests = chests;
        BaseGuard.set(g);
    }

    /** What stands in the zones, noted at the run's start (their chunks are loaded then; later the bot may be far off). */
    final Map<BlockPos, Block> zoneBlocks = new HashMap<>();

    private void noteZoneBlocks(Minecraft mc) {
        zoneBlocks.clear();
        if (mc.level == null) return;
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int[] c : chests.zones())
            for (int x = c[0] - mcb.gather.ChestGuard.SIDE; x <= c[0] + mcb.gather.ChestGuard.SIDE; x++)
                for (int z = c[2] - mcb.gather.ChestGuard.SIDE; z <= c[2] + mcb.gather.ChestGuard.SIDE; z++)
                    for (int y = c[1] - mcb.gather.ChestGuard.BELOW; y <= c[1] + mcb.gather.ChestGuard.ABOVE; y++) {
                        BlockState s = mc.level.getBlockState(q.set(x, y, z));
                        if (!s.isAir()) zoneBlocks.put(q.immutable(), s.getBlock());
                    }
    }

    /** Zones round containers the survey did not reach (see Storage.chestGuard). */
    mcb.gather.ChestGuard chests = mcb.gather.ChestGuard.NONE;

    boolean chestNear(BlockPos p) { return chests.covers(p.getX(), p.getY(), p.getZ()); }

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
        Plan arm = armFirst(mc);
        return arm != null ? arm : ownPlan(mc, stationsNear(mc), seen(mc));
    }

    /** The run's own planner: all it knows, less what a hunt gave up on. */
    Planner ownPlanner() { return base(); }

    /** The plan for the goal, without a first weapon. */
    Plan ownPlan(Minecraft mc, Set<String> near, Set<String> seen) {
        Plan p = planner(mc, ownPlanner(), Set.of(), near, seen).apply(goal);
        if (!concrete || startMs == 0 || restocking) return p;   // (before the start the list of what can't be had is made for all items alike, see prepare)
        boolean dropped = false;
        for (var e : p.cannot().entrySet())
            if (mcb.gather.Concrete.isConcrete(e.getKey()) && goal.containsKey(e.getKey())) { giveUpColour(e.getKey(), e.getValue()); dropped = true; }
        return dropped ? planner(mc, ownPlanner(), Set.of(), near, seen).apply(goal) : p;
    }

    /** (concrete) This colour is not gathered and not built: said, and the run goes on with the rest. */
    private void giveUpColour(String item, String why) {
        Integer n = goal.remove(item);
        if (n == null) return;
        cannot.remove(item);
        gaps.items().merge(GameFacts.item(item), n, Integer::sum);
        gaps.why().putIfAbsent(GameFacts.item(item), why);
        String m = n + " " + item + " (" + why + ")";
        leftOut = leftOut == null ? m : leftOut + "; " + m;
        note("  left out: " + m);
        say("leaving out " + m + "; going on with the rest");
    }

    /** What a bot with nothing makes first where mobs are: with bare hands a zombie takes 20 strikes, with this 5. */
    static final String FIRST_WEAPON = "wooden_sword";
    private boolean armSaid, noArms, bareGoal;
    /** (recovery rules) Rounds and failed steps for it so far, and whether the step now is one: past either count the run goes on without. */
    private int armRounds, armFails;
    private boolean arming;
    static final int ARM_ROUNDS = 20, ARM_FAILS = 3;

    private void giveUpArms(String why) {
        noArms = true;
        note("  no first weapon: " + why + "; going on without");
    }

    /** What is carried, with what bulk gathering has put into its caches. */
    Map<String, Integer> haveWithCaches(Minecraft mc) {
        Map<String, Integer> have = carried(mc.player);
        if (bulk == null) return have;
        have = new HashMap<>(have);
        for (var e : bulk.cached().entrySet()) have.merge(e.getKey(), e.getValue(), Integer::sum);
        return have;
    }

    /** The plan for a first weapon, or null: one is carried (a sword or an axe), no mobs (peaceful), not a survival launch, or it can't be made. */
    private Plan armFirst(Minecraft mc) {
        if (!mcbc.Care.on() || noArms || depotGoal != null || restocking || mc.level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) return null;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (s.is(net.minecraft.tags.ItemTags.SWORDS) || s.is(net.minecraft.tags.ItemTags.AXES)) { armRounds = armFails = 0; return null; }
        }
        bareGoal = true;
        Plan p = planner(mc).apply(new LinkedHashMap<>(Map.of(FIRST_WEAPON, 1)));
        bareGoal = false;
        if (p.done() || !p.cannot().isEmpty()) { noArms = true; note("  no first weapon to be had: " + p.cannot()); return null; }
        if (!armSaid) { armSaid = true; note("  a " + FIRST_WEAPON + " first (mobs, and no weapon carried)"); }
        return p;
    }

    /** The plan for a goal with what is carried, stored and near now (looked up once: finding out what can't be had asks for many). */
    java.util.function.Function<Map<String, Integer>, Plan> planner(Minecraft mc) { return planner(mc, ownPlanner(), Set.of(), stationsNear(mc), seen(mc)); }

    /** With another planner (one that knows less), and without what storage has of {@code notStored}. */
    Plan plan(Minecraft mc, Planner planner, Set<String> notStored) {
        return plan(mc, planner, notStored, stationsNear(mc), seen(mc));
    }

    Set<String> stationsNear(Minecraft mc) {
        Set<String> near = new HashSet<>();
        if (findStation(mc, Blocks.CRAFTING_TABLE, STATION_R) != null) near.add(Planner.TABLE);
        if (findStation(mc, Blocks.FURNACE, STATION_R) != null) near.add(Planner.FURNACE);
        return near;
    }

    Plan plan(Minecraft mc, Planner planner, Set<String> notStored, Set<String> near, Set<String> seen) { return planner(mc, planner, notStored, near, seen).apply(goal); }

    private java.util.function.Function<Map<String, Integer>, Plan> planner(Minecraft mc, Planner planner, Set<String> notStored, Set<String> near, Set<String> seen) {
        Map<String, Integer> have = SilkTool.apart(mc.player, carried(mc.player), goal.keySet());
        if (facts.planner.digSpeeds != null) {   // (the recovery rules' planners know less of the ways, but the same of the tools)
            planner.digSpeeds = facts.planner.digSpeeds;
            planner.spareTools = facts.planner.spareTools;
            planner.usesLeft = usesLeft(mc.player);
        }
        shareSmelts(mc, planner);
        Storage.Held h = storage == null ? null : storage.held();
        Map<String, Integer> supply = h == null ? null : less(h.supplyHas(), notStored), all = h == null ? null : less(h.all(), notStored);
        return g -> {
            // (bulk: a load of the goal, less what is cached; null once it carries. The build's own goal only, not the parts asked about, nor a fetch for a paused build)
            if (bulk != null && depotGoal == null && !restocking && g == goal && (planner == facts.planner || planner == facts.netherPlanner || planner == huntless)) {
                Plan p = bulk.plan(mc, have, near, seen);
                if (p != null && (!p.cannot().containsKey("chest") || goal.containsKey("chest"))) return p;
                if (p != null) { note("no chest to be had for caches (" + p.cannot().get("chest") + "): no bulk gathering"); bulk = null; storage.cachesClosed = false; }
            }
            return mcb.gather.StockPlan.plan(planner, depotGoal, () -> then != null || bareGoal ? g : withTemp(mc, g, have, seen), have, supply, all, near, seen);
        };
    }

    /** How far a smelt of this plan may be split. In the base one furnace only: more would be left standing there. */
    void shareSmelts(Minecraft mc, Planner planner) {
        boolean base = storage != null && storage.inBase(mc.player.getX(), mc.player.getY(), mc.player.getZ(), 2);
        planner.maxFurnaces = base ? 1 : furnaces;
        planner.furnacesNear = 0;
        if (planner.maxFurnaces <= 1) return;
        java.util.Set<BlockPos> found = new java.util.HashSet<>();
        for (BlockPos q; found.size() < planner.maxFurnaces && (q = findStation(mc, Blocks.FURNACE, STATION_R, found)) != null; ) found.add(q);
        planner.furnacesNear = found.size();
    }

    private static Map<String, Integer> less(Map<String, Integer> m, Set<String> not) {
        if (not.isEmpty()) return m;
        Map<String, Integer> out = new LinkedHashMap<>(m);
        out.keySet().removeAll(not);
        return out;
    }

    mcb.gather.TempBlocks temp;

    /** The planner without what a hunt gave up on ({@link Planner#without}); null while there is none. */
    private Planner huntless;

    /** The goal with its temporary blocks of the kind that is cheapest now ({@link mcb.gather.TempBlocks#goal}). */
    Map<String, Integer> withTemp(Minecraft mc, Map<String, Integer> have, Set<String> seen) { return withTemp(mc, goal, have, seen); }

    private Map<String, Integer> withTemp(Minecraft mc, Map<String, Integer> goal, Map<String, Integer> have, Set<String> seen) {
        if (temp == null) temp = new mcb.gather.TempBlocks(GatherBridge.tempKinds(schem, grassText != null), GatherBridge.tempCount(schem), this::note);
        Map<String, Integer> all = restocking ? new LinkedHashMap<>(goal)   // (the build has started: only what it ran out of)
            : temp.goal(goal, have, seen, mc.player.getBlockY() < 56 && !mc.level.canSeeSky(mc.player.blockPosition().above()));
        if (goal == this.goal) planned = all;   // (not the parts of it that the search for what can't be had asks about)
        return all;
    }

    /** The build's goal with its temporary blocks, as last planned with. */
    private Map<String, Integer> planned;

    /** For the reports: the build's plan with the stations at hand and everything in sight. It chooses no temporary blocks (that choice sticks). */
    Plan ahead(Minecraft mc) {
        Storage.Held h = storage == null ? null : storage.held();
        return mcb.gather.StockPlan.plan(base(), null, () -> planned == null ? goal : planned, SilkTool.apart(mc.player, haveWithCaches(mc), goal.keySet()), h == null ? null : h.supplyHas(), h == null ? null : h.all(),
            Set.of(Planner.TABLE, Planner.FURNACE), null);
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
            else if (s instanceof Step.Hunt h) gather.merge(h.item(), h.count(), Integer::sum);
            else if (s instanceof Step.Craft c) { if (i == 0 || !c.recipe().equals(folded)) make.merge(c.recipe().output(), c.times() * c.recipe().count(), Integer::sum); }
            else if (s instanceof Step.Smelt sm) make.merge(sm.recipe().output(), sm.times(), Integer::sum);
            else if (s instanceof Step.Fill f) make.merge(f.item(), f.count(), Integer::sum);
            else if (s instanceof Step.Obsidian o) make.merge(Planner.OBSIDIAN, o.count(), Integer::sum);
            else if (s instanceof Step.Harden h) make.merge(h.recipe().output(), h.times(), Integer::sum);
            else if (s instanceof Step.Strip sp) make.merge(sp.recipe().output(), sp.count(), Integer::sum);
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

    /** How many blocks the carried tools still break, per kind. */
    static Map<String, Integer> usesLeft(LocalPlayer p) {
        Map<String, Integer> out = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (s.isDamageableItem()) out.merge(GameFacts.id(s.getItem()), GameFacts.uses(s), Integer::sum);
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
        List<mcb.gather.Farm> farms = FarmStore.kept();
        for (int dy = -16; dy <= 24; dy += 1) for (int dx = -32; dx <= 32; dx += 2) for (int dz = -32; dz <= 32; dz += 2) {
            q.set(p.getX() + dx, p.getY() + dy, p.getZ() + dz);
            if (storage != null && storage.inBase(q.getX(), q.getZ(), 0) || chestNear(q)) continue;
            if (mcb.gather.Farm.at(farms, q.getX(), q.getY(), q.getZ()) != null) continue;
            String id = ids.get(mc.level.getBlockState(q).getBlock());
            if (id != null) out.add(id);
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------------- the loop

    /** Every client tick (Driver.preTick). */
    public static void tick(Minecraft mc) {
        ConcreteAction.cleanupTick(mc);   // (a concrete block left by a stop or a pause)
        StripYard.tick(mc);   // (also when paused or stopped: no block put down for stripping stays)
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
    private static final boolean STRIP_TRAP = onUnlessOff("MCB_STRIPTRAP"), DIRT_ONCE = onUnlessOff("MCB_DIRTONCE"),
        SUPPLY_AGAIN = onUnlessOff("MCB_SUPPLYAGAIN"), CHEST_ONCE = mcb.bot.Sw.env("MCB_CHESTONCE") != null,
        SAND_COLUMN = onUnlessOff("MCB_SANDCOL");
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
        if (stripFree) return true;
        // and really shut in: on open ground the walk finds another way later, digging into the cliff before it made it worse
        return stripFree = stillFor >= 100 && stillFor % 20 == 0 && mcb.gather.Pit.shutIn(new mcb.gather.Pit.World() {
            @Override public boolean open(int x, int y, int z) { BlockPos q = new BlockPos(x, y, z); return mc.level.getBlockState(q).getCollisionShape(mc.level, q).isEmpty(); }
            @Override public boolean water(int x, int y, int z) { return mc.level.getFluidState(new BlockPos(x, y, z)).is(net.minecraft.tags.FluidTags.WATER); }
        }, p.getX(), p.getY(), p.getZ());
    }

    private int shutFor;
    private boolean saidShut;

    /** Buried inside the base: nothing may be broken there, so a cave-in held the bot until lava came (seen). On the
     *  way out or home, shut in for 2 s: the natural blocks round the pocket may be broken, nothing else. */
    private boolean shutIn(Minecraft mc, boolean inBase) {
        BaseGuard guard = BaseGuard.active();
        java.util.Set<BlockPos> dig = inBase && action.wayOut() ? ShutIn.blocksToDig(mc.level, mc.player.blockPosition()) : java.util.Set.of();
        shutFor = dig.isEmpty() ? 0 : shutFor + 1;
        if (shutFor < 40) dig = java.util.Set.of();
        if (guard != null) guard.dugOut = dig;
        if (dig.isEmpty()) return false;
        if (!saidShut) { saidShut = true; note("  shut in inside the base: digging out through the natural blocks round it"); }
        return true;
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
            if (js.equals("NONE") || js.equals("DONE")) { if (!gatherAgain(mc)) finish(mc); }
            else if (js.equals("PAUSED")) buildPaused(mc);
            else { forgetPause(); mouseSeen = mouseMoves; }
            return;
        }
        // the build no longer waits for the items: the player resumed or stopped it, or the player died. The build is theirs again
        if (restocking && (comingBack ? mcbc.McbcPort.pauseReason() == null : mcbc.McbcPort.restockKey() == null)) { standDown(mc); return; }
        if (state == State.PAUSED) return;
        if (mc.player.isDeadOrDying()) {
            String cause = then == null ? "" : NetherRun.deathCause(mc);   // (a kit run names the cause; builds end as before)
            if (cause == null && ++deadT < 40) return;
            fail(mc, "the player died" + (then == null ? "" : cause == null ? " (cause not told)" : " (" + cause + ") at " + mc.player.blockPosition().toShortString()));
            return;
        }
        String owner = ownerKeys.pressed(mc);
        if (owner == null && restocking && mouseTurned()) owner = "you turned the view";   // (it fetches for a build that was to wait for the player)
        if (owner != null) {
            if (state == State.SURVEY) { fail(mc, owner); return; }
            if (watch != null && !owner.startsWith(OwnerKeys.SCREEN)) { stop(mc, owner); return; }   // (as every other part of a nether run)
            pause(mc, owner);
            return;
        }
        if (!(action instanceof ObsidianAction ob && ob.atPool()) && escapeTick(mc)) return;
        if (lavaTick(mc)) return;
        if (careTick(mc)) return;
        if (archerTick(mc)) return;
        if (shelterDue(mc)) return;
        // (at a lava pool the obsidian step looks out for itself: fleeing 10 blocks at the sight of lava would never let it start)
        if (!(action instanceof ObsidianAction oa && oa.atPool()) && hazardTick(mc)) return;
        if (surface(mc)) return;
        String over = watch == null ? null : watch.home(mc);
        if (over != null) { fail(mc, over); return; }
        if (action == null && state == State.RUNNING && huntDue(mc)) { action = new HuntAction(); note("  " + action + " (food " + mc.player.getFoodData().getFoodLevel() + ", nothing to eat carried)"); }
        if (action == null && state == State.SURVEY) action = new SurveyAction();   // (after walking away from lava or fire)
        if (action == null && state == State.RUNNING && ConcreteAction.leftBehind(mc)) { action = new ConcreteAction(this, null); phase = action.toString(); }
        if (action == null) {
            // a container that opened late: with it open nothing gets onto the hotbar ("no crafting_table carried")
            // (the round starts a tick later: a close and the next clicks in one tick is nothing a player does)
            if (mc.player.containerMenu != mc.player.inventoryMenu) { if (lateMenus > 0 && Chests.isBoxMenu(mc.player.containerMenu)) lateMenus--; mc.player.closeContainer(); return; }
            if (StripYard.standing(mc)) { action = new StripAction(this, null); phase = action.toString(); return; }
            if (stillSmelting != null) { action = stillSmelting; stillSmelting = null; phase = action.toString(); note("  going on: emptying the furnaces filled before"); return; }
            rounds++;
            if (!recoverRead) { recoverRead = true; recover = Recover.of(this); }
            boolean rules = recover != null && recover.on();
            if (walkOn != null) { action = walkOn; recover.begin(mc, null); phase = action.toString(); return; }   // (a pause or lava came in between)
            if (rules) {
                String no = recover.noFurther(mc);
                if (no != null) { stopSay = "It " + no + "."; fail(mc, no); return; }
            }
            // (a first weapon is no part of the goal: the rules know nothing of it)
            Plan arm = rules ? armFirst(mc) : null;
            if (arm != null && ++armRounds > ARM_ROUNDS) { giveUpArms("not made in " + ARM_ROUNDS + " rounds"); arm = null; }
            arming = arm != null;
            Plan plan = arming ? arm : rules && depotGoal == null ? null : plan(mc);
            // (a chest for the site that can't be had: decided below, as without the rules)
            if (rules && !arming && (plan == null || plan.cannot().isEmpty())) {
                var move = recover.next(mc);
                if (move.stop() && dropDepot("no chest for the build site")) return;
                boolean end = move.stop() && !lost(move.plan()).isEmpty();   // (else a supply container it could not open has the rest: it goes home and builds)
                if (end && lost(move.plan()).keySet().equals(Set.of("dirt")) && fewerDirt("dirt", 3)) return;
                if (end) move = named(move);
                if (move.rung() != null && (end || !move.stop())) note("  recovery: " + move.rung() + ": " + move.say());
                if (end) stopSay = said(move);
                if (move.rung() != null && !move.stop()) { action = walkOn = new WalkOn(null); recover.begin(mc, null); phase = action.toString(); return; }
                plan = move.plan();
            }
            if (recover != null) recover.round(mc, plan);
            scaffoldRule(mc, plan);
            if (bulk != null) action = bulk.before(mc, plan);
            if (action != null) {
                if (action == Bulk.REPLAN) action = null;
            } else if (plan.done()) {
                if (depotGoal != null) {
                    if (!plan.cannot().isEmpty()) { note("no chest for the build site (" + plan.cannot() + "); carrying loads instead"); depotGoal = null; noDepot = true; return; }
                    action = new PlaceDepot();
                } else {
                    cannot.putAll(lost(plan));   // (storage had it when the plan was shown, and has not now)
                    if (restocking && !goal.isEmpty() && !mcb.gather.Arrival.hasAll(plan, cannot)) { goWithout(plan); return; }
                    if (!mcb.gather.Arrival.hasAll(plan, cannot)) { fail(mc, "has everything it can get, but can't get " + cannotText()); return; }
                    if (then != null) {
                        release(mc);
                        endMs = System.currentTimeMillis();
                        endGame = mcbc.GameTime.ms();
                        mcbc.ClientRate.log("end");
                        endText = name + ": gathered in " + secs(endMs - startMs);
                        note("END " + endText);
                        state = State.DONE;
                        last = this;
                        current = null;
                        String r = then.get();
                        pass = r == null;
                        if (r != null) say(endText += ", but what it was for did not start: " + r);
                        return;
                    }
                    letThrough = rules ? Set.copyOf(plan.cannot().keySet()) : Set.of();
                    action = new GoHome();
                }
            } else {
                Step s = plan.first();
                steps++;
                lastStep = s;
                note("round " + rounds + ": " + s + (s instanceof Step.Take ? " (takes " + plan.take() + ")" : ""));
                if (rounds == 1) note("  plan: " + plan.steps());
                if (watch != null && !(s instanceof Step.Gather)) { fail(mc, "no " + s + " in the Nether"); return; }   // (a pickaxe out of crimson planks, say)
                boolean toSite = DEPOT_GATHER && bulk == null;   // (bulk gathering carries its loads itself)
                if (toSite && chestsForGathered(mc)) return;
                if (toSite) { inputs.clear(); inputs.putAll(inputsOf(plan.steps())); }
                if (!(s instanceof Step.Take) && toSite && bagFull(mc, 3)) action = deposit(mc);
                else if (s instanceof Step.Take) action = haul(mc, plan);
                else if (hauled && !wentToSite && mc.player.blockPosition().distSqr(home) > 40 * 40) action = new WalkToSite();
                else if (s instanceof Step.Gather g) action = new GatherAction(g);
                else if (s instanceof Step.Hunt h) action = new ShearAction(this, h);
                else if (s instanceof Step.Craft c) action = c.recipe().station() == Recipe.Station.CARVE ? new CarveAction(c) : new CraftAction(c);
                else if (s instanceof Step.Smelt sm) action = sm.loads().size() > 1 ? new BatchSmeltAction(sm) : new SmeltAction(sm);
                else if (s instanceof Step.Fill f) action = new FillAction(f);
                else if (s instanceof Step.Obsidian o) action = new ObsidianAction(o);
                else if (s instanceof Step.Strip sp) action = new StripAction(this, sp);
                else if (s instanceof Step.Trip t) { setOff(mc, t); return; }
                else if (s instanceof Step.Harden h) action = new ConcreteAction(this, h);
            }
            if (action == null) return;
            if (recover != null) recover.begin(mc, plan.done() || action instanceof WalkToSite ? null : plan.first());
            phase = action.toString();
        }
        // what Baritone may do here: nothing broken or placed in the base; nothing placed while carrying from storage
        // (a named farm counts like the base here: Baritone cannot be told to leave one area alone)
        boolean inBase = storage != null && storage.inBase(mc.player.getX(), mc.player.getY(), mc.player.getZ(), 2)
            || BaseGuard.farmNear(mc.player.blockPosition(), 2) != null;
        climbGuard();
        boolean strip = STRIP_TRAP && inBase && stuckInStrip(mc);
        if (!inBase) { stripFree = false; stillAt = null; }
        BaseGuard.diggingOut = strip;   // (before the rules: they make the path anew)
        boolean shut = shutIn(mc, inBase);
        GatherBaritone.rules(action.breakOk() && (!inBase || strip || shut || action.breakInBase()),
            action.placeOk() && (!inBase || strip || (action.placeInBase() && inMargin(mc.player.blockPosition()))));
        scaffoldTick(mc);
        String r = action.tick(mc);
        boolean late = recover != null && recover.tick(mc) && r == null;
        if (late) action.stop(mc);
        if (r == null && !late) return;
        Action done = action;
        action = null;
        done.letGo(mc);
        if (done instanceof GoHome) digHome = false;   // (not before: after a pause or lava the walk begins anew, and still digs)
        if (done instanceof SurveyAction) { surveyed(mc); return; }
        if (late) { goOn(mc, recover.again(mc, mc.player.blockPosition()), "took too long"); return; }
        if (r.equals(OK)) {
            if (done instanceof WalkOn) { walkOn = null; return; }   // (on the way to try again: the same failure still counts on)
            sameFailures = 0;
            if (recover != null) recover.worked(mc);
            return;
        }
        if (done instanceof GoHome) {
            if (r.equals(BUILD)) return;
            var f = mcb.gather.recover.Failure.of(r, null);
            if (recover != null && recover.on() && f.kind() == mcb.gather.recover.Failure.Kind.WALK_HOME) { note("  failed: " + r); goOn(mc, recover.failed(mc, f, home), r); return; }
            fail(mc, r);
            return;
        }
        // a step that failed: plan again (the inventory may have moved on); the same failure thrice ends the run
        note("  failed: " + r);
        // a hunt that found nothing is not tried again: the item is given up, and the rest is still gathered
        if (done instanceof ShearAction h && h.giveUp != null) {
            huntless = ownPlanner().without(h.item(), h.giveUp);
            if (recover != null) recover.gone(h.item(), h.giveUp);
            note("  no more hunting for " + h.item() + ": on with the rest");
            sameFailures = 0; lastFailure = null;
            return;
        }
        // (seen in a swamp: the grass is under water, Baritone does not mine it, by hand a few dirt in minutes, then
        // "Baritone found no grass_block to mine" thrice) a dirt round that fails: the temporary blocks are cobblestone
        // from now on (withTemp keeps it so); the next round plans for that instead
        if (done instanceof GatherAction ga && "dirt".equals(ga.g.item()) && temp != null && temp.dirtFailed()) {
            walkSlack.move("dirt", "cobblestone");
            note("  temporary blocks: cobblestone (the dirt round failed)");
            sameFailures = 0; lastFailure = null;
            return;
        }
        if (done instanceof ConcreteAction c && c.noWater) {
            for (String k : new ArrayList<>(goal.keySet())) if (mcb.gather.Concrete.isConcrete(k)) giveUpColour(k, r);
            sameFailures = 0; lastFailure = null;
            return;
        }
        if (done instanceof HaulAction h && h.learnt) { sameFailures = 0; lastFailure = null; return; }   // (each container is found out once)
        if (r.equals(lastFailure)) sameFailures++;
        else { sameFailures = 1; lastFailure = r; }
        if (concrete && !restocking && sameFailures >= 3) {
            // (concrete) a step only some colours need (their flower not found): those colours are given up, not the run
            List<String> blamed = done instanceof ConcreteAction ? goal.keySet().stream().filter(mcb.gather.Concrete::isConcrete).toList()
                : done instanceof GatherAction ga ? mcb.gather.Concrete.blamed(facts.planner, goal, carried(mc.player), ga.g.item()) : List.of();
            if (!blamed.isEmpty()) {
                for (String k : blamed) giveUpColour(k, r);
                sameFailures = 0; lastFailure = null;
                return;
            }
        }
        if (leaveLeavesOut(mc, done)) { sameFailures = 0; lastFailure = null; return; }
        if (fewerDirt(done instanceof GatherAction ga ? ga.g.item() : null, sameFailures)) return;
        if (arming && recover != null && recover.on()) { if (++armFails >= ARM_FAILS) giveUpArms(r); return; }
        if (recover != null && recover.on() && !(done instanceof PlaceDepot)) { recoverFrom(mc, done, r); return; }
        if (sameFailures < 3) return;
        if (recover == null || !recover.on() || !dropDepot(r)) fail(mc, r);
    }

    /** {@code item} (null: no gathering step) failed {@code times} times in a row: true when it goes on with the dirt it has. */
    private boolean fewerDirt(String item, int times) {
        if (!DIRT_ONCE && times < 3) return false;
        Minecraft mc = Minecraft.getInstance();
        // (a build that uses cobblestone, so it can't stand in) it goes on with the dirt it has, see DirtShort
        // (what was added for the way home is not the build's: with it kept back, 4 blocks used on the way up ended the run)
        int raised = "dirt".equals(item) && goal.containsKey("dirt") ? walkSlack.raised("dirt") : 0;
        var after = mcb.gather.DirtShort.failedRound(item, temp == null ? null : temp.kinds, temp != null && temp.switched() ? "cobblestone" : null,
            times, goal.getOrDefault("dirt", 0) - raised, carried(mc.player).getOrDefault("dirt", 0), tempLeast);
        // before the third failure only the build with less dirt acts: every other answer (a build that itself uses dirt gets COBBLESTONE, which
        // nothing here carries out) waits for it, or the first failed search for dirt ends the run
        if (after.what() != mcb.gather.DirtShort.What.FEWER) return false;
        walkSlack.giveUp("dirt");
        goal.put("dirt", after.dirtGoal());
        tempLeast = after.temp();
        note("  temporary blocks: " + after.temp() + " dirt instead of " + GatherBridge.tempCount(schem) + " (no more dirt to be had)");
        sameFailures = 0; lastFailure = null;
        return true;
    }

    // ---- the recovery rules (-Dmcbc.recover=on)

    /** What the player is told when the rules end the run: what is missing, why, and what they can do. */
    private String stopSay;
    /** What the run went home without: a supply container it could not open holds it (GoHome plans with everything, and would send it off again for ever). */
    private Set<String> letThrough = Set.of();
    /** The walk of a way on, until it has ended. */
    private WalkOn walkOn;

    /** The stop {@code m} without calling missing what a supply container holds. */
    private mcb.gather.recover.Recovery.Move named(mcb.gather.recover.Recovery.Move m) {
        Set<String> there = new HashSet<>(m.plan().cannot().keySet());
        there.removeAll(lost(m.plan()).keySet());
        return m.without(there);
    }

    private static String said(mcb.gather.recover.Recovery.Move m) {
        StringBuilder sb = new StringBuilder(m.say());
        Set<String> advice = new LinkedHashSet<>();
        for (var l : m.left()) advice.add(l.advice());
        for (String a : advice) sb.append(' ').append(a);
        return sb.toString();
    }

    /** The site's chests can't be had or put down: the run carries loads instead. False when there are none to be made. */
    private boolean dropDepot(String why) {
        if (depotGoal == null) return false;
        note(why + "; carrying loads instead");
        depotGoal = null; noDepot = true;
        sameFailures = 0; lastFailure = null;
        if (recover != null) recover.forget();   // (what was given up for the chest is not given up for the build)
        return true;
    }

    private void recoverFrom(Minecraft mc, Action done, String r) {
        var m = recover.failed(mc, mcb.gather.recover.Failure.of(r, recover.step()), mc.player.blockPosition());
        // (the rules may stop before the same failure has come three times)
        if (m.stop() && done instanceof GatherAction ga && fewerDirt(ga.g.item(), 3)) return;
        goOn(mc, m, r);
    }

    /** Takes the way on {@code m} after the failure {@code r}. */
    private void goOn(Minecraft mc, mcb.gather.recover.Recovery.Move m, String r) {
        if (m.stop() && dropDepot(r)) return;
        boolean home = recover.kind() == mcb.gather.recover.Failure.Kind.WALK_HOME;
        // (another cell by the box is looked for only from close by, see GoHome: from further off it would be the same walk again)
        if (home && m.rung() == mcb.gather.recover.Recovery.Rung.ELSEWHERE && !nearBox(mc.player.blockPosition())) { goOn(mc, recover.again(mc, this.home), r); return; }
        // (only a supply container it could not open has what is still missing: the next round goes home and builds, as at the start of a round)
        if (m.stop() && !home && m.plan().steps().isEmpty() && lost(m.plan()).isEmpty()) return;
        if (m.stop()) m = named(m);
        note("  recovery: " + m.rung() + ": " + m.say());
        switch (m.rung()) {
            case STOP -> { stopSay = m.left().isEmpty() ? m.say() + " " + recover.advice() : said(m); fail(mc, r); }
            case ELSEWHERE -> {
                if (home) badHomes.add(this.home);   // (the next walk home looks for another cell by the box)
                else if (recover.kind() != mcb.gather.recover.Failure.Kind.STORAGE) {
                    wentToSite = true;   // (else it would walk back to the site first, where the step failed)
                    action = walkOn = new WalkOn(new BlockPos(m.from().x(), m.from().y(), m.from().z()));   // (a container is left out by itself)
                }
            }
            case OTHER_WAY -> { if (home) digHome = true; }
            case START_FRESH -> action = walkOn = new WalkOn(null);
            default -> { }   // (SET_ASIDE, LEAVE: the next round plans without it)
        }
        if (action != null) { recover.begin(mc, null); phase = action.toString(); }
    }

    /** Recovery: away from where a step failed ({@code from}), or home to start afresh (null). Getting stuck on the way is no failure of its own. */
    private final class WalkOn extends Action {
        final BlockPos from;
        int limit;

        WalkOn(BlockPos from) { this.from = from; }

        @Override String tick(Minecraft mc) {
            BlockPos p = mc.player.blockPosition();
            double d = from == null ? Math.sqrt(p.distSqr(home)) : Math.hypot(p.getX() - from.getX(), p.getZ() - from.getZ());
            if (t == 0) {
                limit = from == null ? 20 * (120 + (int) (d / 2)) : 20 * 120;
                if (from == null) { badSpots.clear(); unreachable.clear(); }
            }
            if (from == null ? d <= 4 : d > mcb.gather.recover.Recovery.Limits.DEFAULT.near() + 8) { GatherWalk.cancel(); return OK; }
            if (t > limit) { GatherWalk.cancel(); note("  recovery: it did not get there in time, and goes on from here"); return OK; }
            if (t++ == 0 || (!GatherWalk.walking() && t % 40 == 0)) { if (from == null) GatherWalk.walkNear(home, 3); else GatherWalk.runAwayFrom(from, 48); }
            return null;
        }

        @Override void stop(Minecraft mc) { GatherWalk.cancel(); }

        @Override boolean placeOk() { return t > 20 * 45; }

        @Override public String toString() { return from == null ? "going home to start afresh" : "trying another place"; }
    }

    // ---- out of lava by our own keys (survival launch)
    /** Water a burning player runs to: this far (blocks), if it lives that long (one health a second, 5 blocks a second). */
    private static final int WATER_R = 24;
    private boolean swimming;
    private BlockPos toWater;
    private int waterT, lavaOuts;

    /** In lava: at once and by our own keys to the nearest bank ({@link mcb.gather.LavaWay}); Baritone makes no path that
     *  starts in lava. Out of it and still burning: to water, if some is near enough. True while it does. */
    private boolean lavaTick(Minecraft mc) {
        if (!mcbc.Care.on()) return false;
        LocalPlayer p = mc.player;
        if (p.isInLava()) {
            if (!swimming) {
                swimming = true;
                toWater = null;
                lavaOuts++;
                note("  in lava at " + p.blockPosition().toShortString() + " (health " + Math.round(p.getHealth()) + "): swimming out");
                endCare();
                if (action != null) action.stop(mc);
                action = state == State.SURVEY ? new SurveyAction() : null;
                GatherWalk.cancel();
                phase = "swimming out of lava";
            }
            BlockPos at = p.blockPosition();
            var way = mcb.gather.LavaWay.out((x, y, z) -> lavaCell(mc, x, y, z), at.getX(), at.getY(), at.getZ());
            mc.options.keyJump.setDown(true);
            if (way != null) {
                // (the first cell while it is not reached; the bank itself once it is the next one)
                int[] c = way.get(0);
                p.setYRot((float) (Mth.atan2(c[2] + 0.5 - p.getZ(), c[0] + 0.5 - p.getX()) * Mth.RAD_TO_DEG) - 90f);
                p.setXRot(0);
            }
            mc.options.keyUp.setDown(true);
            return true;
        }
        if (swimming) {
            // (a step onto the bank, not back in: the keys stay while it is in the air over the edge)
            if (!p.onGround() && !p.isInWater()) return true;
            swimming = false;
            mc.options.keyUp.setDown(false); mc.options.keyJump.setDown(false);
            note("  out of the lava at " + p.blockPosition().toShortString() + " (health " + Math.round(p.getHealth()) + (p.isOnFire() ? ", burning)" : ")"));
            toWater = p.isOnFire() ? water(mc) : null;
            waterT = 0;
            if (toWater != null) { note("  to the water at " + toWater.toShortString()); phase = "running to water"; GatherBaritone.stand(toWater, false); }
        }
        if (toWater == null) return false;
        if (p.isOnFire() && ++waterT < 20 * 12 && (waterT < 10 || GatherWalk.walking())) return true;
        toWater = null;
        GatherWalk.cancel();
        return false;
    }

    private static int lavaCell(Minecraft mc, int x, int y, int z) {
        BlockPos q = new BlockPos(x, y, z);
        BlockState s = mc.level.getBlockState(q);
        if (s.getFluidState().is(net.minecraft.tags.FluidTags.LAVA)) return mcb.gather.LavaWay.LAVA;
        if (s.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) return mcb.gather.LavaWay.WATER;
        return s.getCollisionShape(mc.level, q).isEmpty() ? mcb.gather.LavaWay.OPEN : mcb.gather.LavaWay.SOLID;
    }

    /** The nearest water with air over it a burning player can reach alive, or null. */
    private static BlockPos water(Minecraft mc) {
        LocalPlayer p = mc.player;
        BlockPos c = p.blockPosition(), best = null;
        double far = Math.min(WATER_R, p.getHealth() * 4), bd = far * far;
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int dy = -6; dy <= 4; dy++) for (int dz = -WATER_R; dz <= WATER_R; dz++) for (int dx = -WATER_R; dx <= WATER_R; dx++) {
            double d = dx * dx + 4 * dy * dy + dz * dz;
            if (d >= bd) continue;
            if (mc.level.getFluidState(q.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz)).is(net.minecraft.tags.FluidTags.WATER) && mc.level.getBlockState(q.move(0, 1, 0)).isAir()) { bd = d; best = q.below().immutable(); }
        }
        return best;
    }

    // ---- under fire (survival launch)
    /** An archer follows and shoots to 16 blocks; the bot runs until it is this far off, for at most RUN_MAX ticks. */
    static final int OUT_OF_BOW = 24, RUN_MAX = 20 * 12;
    /** From this much armour on it does not run from an archer (an arrow takes about half in iron). */
    static final int BOW_ARMOUR = 10;
    private BlockPos archer;
    private int runT;

    /**
     * Hit by an archer out of its reach, a bot with a weapon goes for it ({@link mcbc.Care#charge}); without one, and with little armour, it runs out of the bow's range, then goes on. On hard an arrow takes 6 and
     * comes every 40 ticks: four of them. Waiting round the nearest corner was tried and is no good (1 of 6 passed): the archer walks up
     * until it sees the bot again, from farther than a sword reaches. True while it runs.
     */
    private boolean archerTick(Minecraft mc) {
        if (!mcbc.Care.on() || state != State.RUNNING) return false;
        LocalPlayer p = mc.player;
        if (archer == null) {
            if (!p.onGround()) return false;
            archer = mcbc.Care.archer(mc);
            if (archer == null) return false;
            if (mcbc.Care.charge(mc)) {
                note("  under fire from " + archer.toShortString() + " (health " + Math.round(p.getHealth()) + "): going for it");
                archer = null;
                handOver(mc);
                return true;
            }
            if (p.getArmorValue() >= BOW_ARMOUR) { archer = null; return false; }
            if (action != null) action.stop(mc);
            action = null;
            holeAt = null;
            GatherWalk.cancel();
            GatherBaritone.rules(true, true);
            GatherWalk.runAwayFrom(archer, OUT_OF_BOW);
            runT = 0;
            phase = "running from an archer";
            note("  under fire from " + archer.toShortString() + " (health " + Math.round(p.getHealth()) + "): out of its range");
            return true;
        }
        if (++runT < RUN_MAX && (runT < 10 || GatherWalk.walking())) return true;
        GatherWalk.cancel();
        note("  ran for " + runT + " ticks, " + Math.round(Math.sqrt(p.blockPosition().distSqr(archer))) + " blocks from where it stood (health " + Math.round(p.getHealth()) + ")");
        archer = null;
        return false;
    }

    // ---- shut in (survival launch)
    /** Weak with mobs about: the bot digs in below this health and comes out above that; a hole that heals nothing for a minute is left. */
    static final float WEAK = 10, STRONG = 18;
    /** What to do at night, -Dmcbc.night: auto (the default) = fight on as long as the gear is sufficient for a horde ({@link mcb.gather.HordeGear},
     *  asked anew all the time), else dig in until morning; hide = always dig in; on = never. A gathering bot should deal with
     *  hostile mobs. only hide when current equipment is not sufficient to deal with hordes of mobs". */
    static final int DAWN_WAIT = 1540;
    private static final String NIGHT = System.getProperty("mcbc.night", "auto");
    private long shelterAfter;
    /** Where it digs in, while it walks there. */
    private BlockPos holeAt;
    private int holeT;

    private static boolean hides(Minecraft mc) {
        return night(mc) && ("hide".equals(NIGHT) || !"on".equals(NIGHT) && !mcbc.Care.sufficient(mc.player));
    }
    int shelters;

    private static boolean night(Minecraft mc) {
        long t = Math.floorMod(mc.level.getOverworldClockTime(), 24000L);
        return mc.level.dimension() == net.minecraft.world.level.Level.OVERWORLD && t >= 12542 && t < 23460;
    }

    /** Whether waiting heals: from food 18 on, or with a meal in the pockets. (Without either it stood in its hole for a minute, came out, was
     *  as weak as before and looked for the next one, which broke off its hunt every 5 s until the run ended:) */
    private static boolean canHeal(LocalPlayer p) { return p.getFoodData().getFoodLevel() >= 18 || eatable(p) > 0; }

    /** Begins to dig in when it is time to; true then (care has the player from the next tick on). */
    private Action lidAction;
    private int lidTries;

    /**
     * Night, on sand, nothing to close a hole with: four sand, one sandstone in the inventory's own grid, and then the usual hole. The sand
     * lid falls in (advisers' idea: 3 of 90 desert nights lost; walls of sand, tried before, stopped the bot short of a better hole).
     * True while it is under way.
     */
    private boolean makeLid(Minecraft mc) {
        LocalPlayer p = mc.player;
        var under = mc.level.getBlockState(p.blockPosition().below());
        boolean red = under.is(Blocks.RED_SAND);
        if (lidTries >= 6 || !(red || under.is(Blocks.SAND)) || inMargin(p.blockPosition()) || mcbc.Care.hasLid()) return false;
        String sand = red ? "red_sand" : "sand", stone = red ? "red_sandstone" : "sandstone";
        int have = count(p, red ? Items.RED_SAND : Items.SAND);
        if (action != null) action.stop(mc);
        GatherWalk.cancel();
        lidTries++;   // (the gathering too: one that ends without sand began again for ever)
        if (have < 4) action = new GatherAction(new Step.Gather(sand, 4 - have, new mcb.gather.Source(sand, List.of(sand), List.of(), 1.2)));
        else {
            List<List<String>> four = java.util.Collections.nCopies(4, List.of(sand));
            action = new CraftAction(new Step.Craft(mcb.gather.Recipe.craft("minecraft:" + stone, true, stone, 1, four), 1, Map.of(sand, 4)));
        }
        lidAction = action;
        phase = action.toString();
        note("  a lid for the shelter: " + action);
        return true;
    }

    private boolean shelterDue(Minecraft mc) {
        if (lidAction != null) { if (action == lidAction) return false; lidAction = null; shelterAfter = 0; }
        if (holeAt != null && mcbc.Care.on() && state == State.RUNNING) return walkToHole(mc);
        if (!mcbc.Care.on() || state != State.RUNNING || mc.level.getGameTime() < shelterAfter || mc.level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) return false;
        LocalPlayer p = mc.player;
        if (!night(mc)) lidTries = 0;
        boolean hide = hides(mc), weak = p.getHealth() <= WEAK && mcbc.Care.mobs(mc, 24) > 0 && canHeal(p);
        if (!(hide || weak) || !p.onGround() || p.isInWater()) return false;
        // (a hole takes 60 ticks, a zombie makes 6 blocks in that time and strikes down into it: stone sword, horde z2s1, dug in at health 9.8
        // with two zombies near and died in the pit with one strike of its own)
        if (mcbc.Care.mobs(mc, HOLE_CLEAR) > 0) return weak && runFromMobs(mc);
        shelterAfter = mc.level.getGameTime() + 20;   // (where there is no place for a hole: looked at again in a second, on the way)
        BlockPos c = p.blockPosition(), h = mcbc.Care.hole(mc);
        if (h == null && hide && makeLid(mc)) return false;
        if (h == null || storage != null && storage.inBase(h.getX(), h.getY(), h.getZ(), 2) || inMargin(h)) return false;   // (no holes in the base or beside the build)
        if (!h.equals(c)) {
            if (action != null) action.stop(mc);
            action = null;
            GatherWalk.cancel();
            holeAt = h;
            holeT = 0;
            phase = "looking for shelter";
            GatherBaritone.rules(true, true);   // (outside the base: also up out of a pit or its last hole)
            GatherBaritone.stand(h, false);
            return true;
        }
        return digIn(mc, weak);
    }

    /** On the way to the place for the hole; a few seconds, else it is looked for again. */
    private boolean walkToHole(Minecraft mc) {
        boolean there = mc.player.blockPosition().equals(holeAt) && mc.player.onGround();
        if (!there && ++holeT < 20 * 8 && (holeT < 10 || GatherWalk.walking())) return true;
        GatherWalk.cancel();
        holeAt = null;
        shelterAfter = mc.level.getGameTime() + (there ? 0 : 20 * 5);
        return there && mcbc.Care.mobs(mc, HOLE_CLEAR) == 0 && digIn(mc, mc.player.getHealth() <= WEAK);
    }

    /** No mob this near when it begins to dig; and how far it runs from them first when it is weak. */
    static final int HOLE_CLEAR = 10, RUN_CLEAR = 20;

    /** Weak with mobs near: away from the nearest first (twice as fast as a zombie), the hole comes after. As {@link #archerTick} runs. */
    private boolean runFromMobs(Minecraft mc) {
        BlockPos from = mcbc.Care.nearest(mc, HOLE_CLEAR);
        if (from == null) return false;
        if (action != null) action.stop(mc);
        action = null;
        GatherWalk.cancel();
        GatherBaritone.rules(true, true);
        GatherWalk.runAwayFrom(from, RUN_CLEAR);
        archer = from;   // (the same run: archerTick goes on with it)
        runT = 0;
        phase = "running from mobs";
        note("  weak (health " + Math.round(mc.player.getHealth()) + ") with mobs near: away from them first");
        return true;
    }

    private boolean digIn(Minecraft mc, boolean weak) {
        LocalPlayer p = mc.player;
        BlockPos c = p.blockPosition();
        float[] best = {p.getHealth()};
        long[] gain = {mc.level.getGameTime()};
        if (!mcbc.Care.shutIn(() -> {
            float h = p.getHealth();
            long now = mc.level.getGameTime();
            if (h > best[0]) { best[0] = h; gain[0] = now; }
            // (and a while past dawn: whoever comes up meets the night's mobs; 1,200 simulated nights, deaths 168 -> 133; 2,400 nights, opening at 25,000: 335 -> 238)
            if (hides(mc) || Math.floorMod(mc.level.getOverworldClockTime() - 23460, 24000L) < DAWN_WAIT) return false;
            return h >= STRONG || now - gain[0] > 20 * 60;
        })) return false;
        handOver(mc);
        shelters++;
        shelterAfter = mc.level.getGameTime() + 20 * 5;
        note("  shutting itself in at " + c.toShortString() + " (" + (weak ? "health " + Math.round(p.getHealth()) + ", mobs about" : "night") + ")");
        phase = "shut in until " + (hides(mc) ? "morning" : "healed");
        return true;
    }

    // ---- something to eat (survival launch)
    /** Food at or below this with nothing to eat carried: the bot hunts; and how long it leaves it after it found none (ticks). */
    static final int HUNT_AT = 14, HUNT_AGAIN = 20 * 180;
    private long huntAfter;
    private boolean huntSaid;

    private boolean huntDue(Minecraft mc) {
        if (!mcbc.Care.on() || mc.player.getFoodData().getFoodLevel() > HUNT_AT || mc.level.getGameTime() < huntAfter || eatable(mc.player) > 0) return false;
        if (prey(mc) != null) return true;
        huntAfter = mc.level.getGameTime() + 20 * 10;   // (the look goes over every entity: not on every round)
        if (!huntSaid && mc.player.getFoodData().getFoodLevel() <= mcbc.Config.minFood) { huntSaid = true; say("hungry (food " + mc.player.getFoodData().getFoodLevel() + "): nothing to eat carried and no cow, pig or sheep in sight; going on"); }
        return false;
    }

    private static int eatable(LocalPlayer p) {
        int n = 0;
        for (int i = 0; i < 36; i++) { ItemStack s = p.getInventory().getItem(i); if (mcbc.Care.food(s.getItem())) n += s.getCount(); }
        return n;
    }

    /** The nearest grown cow, pig or sheep within 48 blocks, outside the base (its animals are the player's), or null. */
    private net.minecraft.world.entity.LivingEntity prey(Minecraft mc) {
        net.minecraft.world.entity.LivingEntity best = null;
        double bd = 48 * 48;
        for (var e : mc.level.entitiesForRendering()) {
            if (!(e instanceof net.minecraft.world.entity.animal.Animal a) || !a.isAlive() || a.isBaby() || a.hasCustomName() || a.isLeashed()) continue;
            String k = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(a.getType()).getPath();
            if (!k.equals("cow") && !k.equals("pig") && !k.equals("sheep") && !k.equals("mooshroom")) continue;
            if (storage != null && storage.inBase(a.getX(), a.getY(), a.getZ(), 2)) continue;
            double d = a.distanceToSqr(mc.player);
            if (d < bd && Math.abs(a.getY() - mc.player.getY()) < 12) { bd = d; best = a; }
        }
        return best;
    }

    /** Walks to an animal, strikes it down ({@link mcbc.Care#hunt}) and picks up its meat, until there are a few pieces. Never the reason a run ends. */
    private final class HuntAction extends Action {
        static final int ENOUGH = 4, MAX = 20 * 120;
        private net.minecraft.world.entity.LivingEntity a;
        private BlockPos to, fell;
        private int pickT, walkT;

        @Override public String toString() { return "hunting for food"; }

        @Override String tick(Minecraft mc) {
            if (++t > MAX) return done("not caught in " + MAX / 20 + " s");
            if (fell != null) {   // what it dropped
                if (pickT++ == 0) GatherWalk.walkNear(fell, 0);
                if (pickT < 60 && (pickT < 5 || GatherWalk.walking() || pickT < 20)) return null;
                GatherWalk.cancel();
                fell = null;
                if (eatable(mc.player) >= ENOUGH || eatable(mc.player) > 0 && mc.player.getFoodData().getFoodLevel() >= 18) return done(null);
            }
            if (a != null && !a.isAlive()) { fell = a.blockPosition(); a = null; to = null; pickT = 0; mcbc.Care.hunt(-1); return null; }
            if (a == null && mc.player.getFoodData().getFoodLevel() >= 18) return done(null);   // (what it struck down is eaten already)
            if (a == null || a.isRemoved()) {
                a = prey(mc);
                if (a == null) return done(eatable(mc.player) > 0 ? null : "no more animals near");
                mcbc.Care.hunt(a.getId());
                to = null;
            }
            // (the fight itself starts by its own rule, as soon as the animal is in reach)
            BlockPos at = a.blockPosition();
            if (to == null || at.distSqr(to) > 4 || !GatherWalk.walking() && ++walkT % 20 == 0) { to = at; GatherWalk.walkNear(at, 1); }
            return null;
        }

        private String done(String why) {
            mcbc.Care.hunt(-1);
            huntAfter = mc().level.getGameTime() + (why == null ? 0 : HUNT_AGAIN);
            note("  hunted: " + eatable(mc().player) + " to eat" + (why == null ? "" : " (" + why + ")"));
            return OK;
        }
        private Minecraft mc() { return Minecraft.getInstance(); }

        @Override void stop(Minecraft mc) { mcbc.Care.hunt(-1); GatherWalk.cancel(); }
        @Override void letGo(Minecraft mc) { }
    }

    private void endLava(Minecraft mc) {
        if (swimming) { mc.options.keyUp.setDown(false); mc.options.keyJump.setDown(false); }
        swimming = false;
        toWater = null;
        holeAt = null;
        archer = null;
    }

    /** A mob in reach or a meal due ({@link mcbc.Care}, survival launch only): Baritone stands still, the builder's own
     *  fight and meal have the player, then the step goes on where it was. True while they do. */
    private boolean careTick(Minecraft mc) {
        if (!mcbc.Care.on()) return false;
        LocalPlayer p = mc.player;
        boolean was = mcbc.Care.busy();
        // a menu of the step's own is open (furnace, table, chest) and mobs are upon it: shut it, the fight comes first. With it open care saw
        // nothing to do: at a furnace a bot in full netherite took 34 blows in 411 ticks without a strike and died (horde/busy furnace-netherite)
        if (!was && p.containerMenu != p.inventoryMenu && mc.gui.screen() instanceof AbstractContainerScreen && mcbc.Care.mobs(mc, 4.5) > 0 && mcbc.Care.menuInTheWay(mc)) {
            note("  mobs at an open menu: shutting it");
            if (action != null) { action.letGo(mc); action.stop(mc); action = state == State.SURVEY ? new SurveyAction() : null; }
            p.closeContainer();
            return true;
        }
        // (in lava or on fire the way out comes first; under water with little air, the way up)
        // (burning with a mob upon it the fight comes first: at dawn zombies set it alight, and it took six blows in 85 ticks without a strike)
        if (!was && (p.isInLava() || (p.isOnFire() || fleeT > 0) && mcbc.Care.mobs(mc, 4) == 0 || surfaceT != 0)) return false;
        if (!was && fleeT > 0) { fleeT = 0; hazardCool = 40; GatherWalk.cancel(); }   // (else one fire at dawn counted up to the run's end)
        boolean mine = mcbc.Care.tick(mc, !GatherBaritone.pathing(), this::note);
        if (mine && !was) handOver(mc);
        if (!mine && was) GatherBaritone.hold(false);
        return mine;
    }

    /** Care has the player from now on: Baritone stands still. */
    private void handOver(Minecraft mc) {
        LocalPlayer p = mc.player;
        GatherBaritone.hold(true);
        // a step with a menu open or its hands on something is planned again afterwards; a walk or Baritone's mining just waits
        if (action != null) {
            action.letGo(mc);
            if (!(action instanceof GatherAction || action instanceof HuntAction || action instanceof GoHome || action instanceof WalkToSite)) { action.stop(mc); action = state == State.SURVEY ? new SurveyAction() : null; }
        }
        AimFree.digTarget = null;
        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
    }

    /** The run ends or the player has the controls: care lets go of the player. */
    private void endCare() {
        dropEscape(Minecraft.getInstance());
        if (!mcbc.Care.on()) return;
        mcbc.Care.stop();
        GatherBaritone.hold(false);
    }

    private Step lastStep;
    private static String made(Step s) {
        return s instanceof Step.Gather g ? g.item() : s instanceof Step.Craft c ? c.recipe().output() : s instanceof Step.Smelt m ? m.recipe().output() : null;
    }

    /**
     * A step that failed thrice and was there for leaves: the leaves themselves, or something only the shears for them
     * need. They are left out of the build and the run goes on, rather than ending. False: not such a step.
     */
    private boolean leaveLeavesOut(Minecraft mc, Action done) {
        if (!Sources.shearsOn() || depotGoal != null) return false;
        List<String> kinds = new ArrayList<>(goal.keySet());
        kinds.removeIf(k -> !Sources.SHEARED.contains(k));
        if (kinds.isEmpty()) return false;
        if (done instanceof GatherAction ga && Sources.SHEARED.contains(ga.g.item())) kinds.retainAll(ga.g.anyOf());
        else {
            String what = made(lastStep);
            if (what == null) return false;
            Map<String, Integer> was = new LinkedHashMap<>(goal);
            goal.keySet().removeAll(kinds);
            boolean still = plan(mc).steps().stream().anyMatch(s -> what.equals(made(s)));
            goal.clear();
            goal.putAll(was);
            if (still) return false;
        }
        Map<String, Integer> have = carried(mc.player);
        Storage.Held h = storage == null ? null : storage.held();
        boolean any = false;
        for (String k : kinds) {
            int got = have.getOrDefault(k, 0) + (h == null ? 0 : h.supplyHas().getOrDefault(k, 0));
            int shortBy = goal.get(k) - got;
            if (shortBy <= 0) continue;
            if (got > 0) goal.put(k, got); else goal.remove(k);
            gaps.items().merge(GameFacts.item(k), shortBy, Integer::sum);
            gaps.why().putIfAbsent(GameFacts.item(k), "not found to shear");
            String m = shortBy + " " + k + " could not be got: left out of the build, which goes on without them";
            note("  " + m);
            say(m);
            any = true;
        }
        return any;
    }

    private int surfaceT;

    /** Under water with the air running out (Baritone can stand still there, failing to find a path): swim up first.
     *  True while it does. */
    private boolean surface(Minecraft mc) {
        LocalPlayer p = mc.player;
        boolean under = p.isUnderWater();
        if (surfaceT == 0 && !(under && p.getAirSupply() < 150)) return false;
        if (surfaceT == 0) {
            if (action instanceof ConcreteAction) action.letGo(mc);   // (its sneak key would hold it down)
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
                if (openCol == null && surfaceT < 20 * 60 && digOut(mc, p, head)) return true;
            } else mc.options.keyUp.setDown(false);
            if (surfaceT > 20 * 15) { stopSurfacing(mc); return false; }
            return true;
        }
        stopDigOut(mc);
        mc.options.keyUp.setDown(false);
        if (surfaceT < 10000) surfaceT = 10000;
        if (++surfaceT < 10000 + 30) { mc.options.keyJump.setDown(true); return true; }
        stopSurfacing(mc);
        return false;
    }

    private BlockPos openCol;

    /** No open way to air: along the cheapest one (mcb.gather.WaterExit), digging what is in it. False: there is none. */
    private boolean digOut(Minecraft mc, LocalPlayer p, BlockPos head) {
        int[] c = mcb.gather.WaterExit.next(new mcb.gather.WaterExit.World() {
            @Override public boolean open(int x, int y, int z) { return GatherRun.open(mc, new BlockPos(x, y, z)); }
            @Override public boolean air(int x, int y, int z) { BlockPos q = new BlockPos(x, y, z); return GatherRun.open(mc, q) && mc.level.getFluidState(q).isEmpty(); }
            @Override public int dig(int x, int y, int z) { return digTicksWet(mc, new BlockPos(x, y, z)); }
        }, head.getX(), head.getY(), head.getZ());
        if (c == null) { stopDigOut(mc); return false; }
        BlockPos to = new BlockPos(c[0], head.getY(), c[1]), shut = !open(mc, to) ? to : !open(mc, to.below()) ? to.below() : null;
        if (shut != null) {
            // from the ground if there is any: off it breaking takes five times as long
            mc.options.keyJump.setDown(false); mc.options.keyUp.setDown(false);
            if (!shut.equals(digOutAt)) { note("  under a ceiling: digging out at " + shut.getX() + " " + shut.getY() + " " + shut.getZ()); holdBestTool(mc, mc.level.getBlockState(shut)); digOutAt = shut; }
            lookAt(p, Vec3.atCenterOf(shut));
            AimFree.digTarget = shut;
            mc.options.keyAttack.setDown(true);
            return true;
        }
        stopDigOut(mc);
        // to the middle of its own cell first where the body would catch on the corner
        double ox = head.getX() + 0.5 - p.getX(), oz = head.getZ() + 0.5 - p.getZ();
        boolean alongX = to.getX() != head.getX(), off = Math.abs(alongX ? oz : ox) > 0.18;
        double tx = off ? ox : to.getX() + 0.5 - p.getX(), tz = off ? oz : to.getZ() + 0.5 - p.getZ();
        p.setYRot((float) (Mth.atan2(tz, tx) * Mth.RAD_TO_DEG) - 90f);
        mc.options.keyUp.setDown(true);
        return true;
    }

    private BlockPos digOutAt;

    private void stopDigOut(Minecraft mc) {
        if (digOutAt == null) return;
        mc.options.keyAttack.setDown(false); AimFree.digTarget = null; digOutAt = null;
    }

    /** Ticks to dig the block with the head under water, the feet on the ground; -1: not to be broken (the build, a container, lava beside it, too slow). */
    private static int digTicksWet(Minecraft mc, BlockPos q) {
        if (!GatherRules.mayBreak(q.getX(), q.getY(), q.getZ())) return -1;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) if (mc.level.getFluidState(q.relative(d)).is(net.minecraft.tags.FluidTags.LAVA)) return -1;
        BlockState s = mc.level.getBlockState(q);
        float speed = 1.0f; boolean right = !s.requiresCorrectToolForDrops();
        for (int i = 0; i < 36; i++) {
            net.minecraft.world.item.ItemStack st = mc.player.getInventory().getItem(i);
            speed = Math.max(speed, st.getDestroySpeed(s)); right |= st.isCorrectToolForDrops(s);
        }
        int t = (int) Math.ceil(5 * s.getDestroySpeed(mc.level, q) * (right ? 30.0f : 100.0f) / speed);
        return t > 400 ? -1 : t;
    }

    private void stopSurfacing(Minecraft mc) {
        mc.options.keyJump.setDown(false); mc.options.keyUp.setDown(false);
        surfaceT = 0; openCol = null;
        stopDigOut(mc);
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
    static BlockPos hazardNear(Minecraft mc) {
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
        if ((fleeT > 0 || hazardCool > 0) && sealTick(mc, p)) return true;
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
        if (action instanceof ObsidianAction oa) oa.fledOnTheWay(hz);
        if (action != null) action.stop(mc);   // (the keys it holds, its dig target, its open menu)
        GatherWalk.cancel();
        if (watch != null) watch.limits.fled(hz.getX(), hz.getY(), hz.getZ());
        // the step is planned again afterwards; the survey has no plan: it goes on with the containers not looked into yet
        action = state == State.SURVEY ? new SurveyAction() : null;
        GatherWalk.runAwayFrom(hz, 10);
        fleeT = 200;
        phase = "walking away from lava";
        return true;
    }

    private int escStill, escT;
    private Vec3 escAt;
    private boolean escaping;
    /** Where it began. */
    private int[] escFrom;

    /** Lava within r sideways of the cell, up to 3 over it and r - 1 under it (r 1: what lies lower does not come to it). */
    private static boolean lavaAt(Minecraft mc, BlockPos c, int r) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int dy = 1 - r; dy <= 3; dy++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++)
            if (mc.level.getFluidState(q.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz)).is(net.minecraft.tags.FluidTags.LAVA)) return true;
        return false;
    }

    /**
     * Lava reached it in the base's area, where nothing may be dug, and fleeing left it standing: by its own keys on foot if there is a way
     * ({@link mcb.gather.LavaDig}), else through natural ground ({@link BaseGuard#escapeOk}). True while it does.
     */
    private boolean escapeTick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!escaping) {
            if (fleeT == 0 && hazardCool == 0 || storage == null || !storage.inBase(p.getX(), p.getY(), p.getZ(), 2)) { escAt = null; return false; }
            Vec3 at = p.position();
            if (escAt == null || at.distanceToSqr(escAt) > 0.25) { escAt = at; escStill = 0; return false; }
            if (++escStill < 4) return false;
        }
        BlockPos f = p.blockPosition();
        if (!lavaAt(mc, f, escaping ? 3 : 1) || ++escT > 20 * 30) { endEscape(mc); return false; }
        if (!escaping) escFrom = new int[] {f.getX(), f.getY(), f.getZ()};
        mcb.gather.LavaDig.World w = new mcb.gather.LavaDig.World() {
            @Override public int at(int x, int y, int z) { return lavaCell(mc, x, y, z); }
            @Override public int dig(int x, int y, int z) { return escapeTicks(mc, new BlockPos(x, y, z)); }
        };
        mcb.gather.LavaDig.Step s = mcb.gather.LavaDig.next(w, escFrom, f.getX(), f.getY(), f.getZ(), false);
        if (s == null) s = mcb.gather.LavaDig.next(w, escFrom, f.getX(), f.getY(), f.getZ(), true);
        if (s == null || s.there()) { endEscape(mc); return false; }
        if (!escaping) {
            escaping = true; escT = 0;
            if (action != null) action.stop(mc);
            action = state == State.SURVEY ? new SurveyAction() : null;
            GatherWalk.cancel();
            phase = "getting away from lava";
        }
        if (s.shut() != null) {
            BlockPos b = new BlockPos(s.shut()[0], s.shut()[1], s.shut()[2]);
            mc.options.keyUp.setDown(false); mc.options.keyJump.setDown(false);
            if (!b.equals(BaseGuard.escape)) {
                note("  shut in with lava coming (health " + Math.round(p.getHealth()) + "): digging out at " + b.toShortString() + " (" + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(b).getBlock()).getPath() + ")");
                holdBestTool(mc, mc.level.getBlockState(b));
                BaseGuard.escape = b;
            }
            lookAt(p, Vec3.atCenterOf(b));
            AimFree.digTarget = b;
            mc.options.keyAttack.setDown(true);
            return true;
        }
        stopEscapeDig(mc);
        p.setYRot((float) (Mth.atan2(s.z() + 0.5 - p.getZ(), s.x() + 0.5 - p.getX()) * Mth.RAD_TO_DEG) - 90f);
        p.setXRot(0);
        mc.options.keyUp.setDown(true);
        mc.options.keyJump.setDown(s.y() > f.getY());
        return true;
    }

    /** Ticks to dig the block on the way from lava with the best tool carried; -1: it stays. */
    private int escapeTicks(Minecraft mc, BlockPos q) {
        if (GatherBridge.inBox(schem, origin, q, 0) || !BaseGuard.escapeOk(mc.level, q)) return -1;
        BlockState s = mc.level.getBlockState(q);
        float speed = 1.0f; boolean right = !s.requiresCorrectToolForDrops();
        for (int i = 0; i < 36; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            if (st.getDestroySpeed(s) > speed) { speed = st.getDestroySpeed(s); right = !s.requiresCorrectToolForDrops() || st.isCorrectToolForDrops(s); }
        }
        // (what falls down after it takes a moment more)
        return 1 + (int) Math.ceil(s.getDestroySpeed(mc.level, q) * (right ? 30.0f : 100.0f) / speed) + (mc.level.getBlockState(q.above()).getBlock() instanceof net.minecraft.world.level.block.FallingBlock ? 20 : 0);
    }

    private void stopEscapeDig(Minecraft mc) {
        if (BaseGuard.escape == null) return;
        mc.options.keyAttack.setDown(false); AimFree.digTarget = null; BaseGuard.escape = null;
    }

    /** The run pauses or ends in the middle of it: the keys are let go. */
    private void dropEscape(Minecraft mc) {
        if (!escaping) return;
        escaping = false; escAt = null; escStill = 0; escT = 0;
        stopEscapeDig(mc);
        mc.options.keyUp.setDown(false); mc.options.keyJump.setDown(false);
    }

    private void endEscape(Minecraft mc) {
        escAt = null; escStill = 0; escT = 0;
        if (!escaping) return;
        dropEscape(mc);
        note("  away from the lava at " + mc.player.blockPosition().toShortString() + " (health " + Math.round(mc.player.getHealth()) + ")");
        fleeT = 0; hazardCool = 40;   // (as after any flight)
    }

    private int sealStill, sealWait;
    private Vec3 sealAt;

    /** Fleeing, but it stands still and lava touches it: a block it carries goes into that lava (mcb.gather.LavaSeal). Life comes before what the plan needs them for. */
    private boolean sealTick(Minecraft mc, LocalPlayer p) {
        Vec3 at = p.position();
        if (sealAt == null || at.distanceToSqr(sealAt) > 0.25) { sealAt = at; sealStill = 0; return false; }
        if (++sealStill < 8 || sealWait > 0 && --sealWait > 0) return false;
        BlockHitResult[] on = new BlockHitResult[1];
        BlockPos f = p.blockPosition();
        int[] c = mcb.gather.LavaSeal.next(new mcb.gather.LavaSeal.World() {
            @Override public boolean lava(int x, int y, int z) { return mc.level.getFluidState(new BlockPos(x, y, z)).is(net.minecraft.tags.FluidTags.LAVA); }
            @Override public boolean placeable(int x, int y, int z) { return (on[0] = sealFace(mc, p, new BlockPos(x, y, z))) != null; }
        }, f.getX(), f.getY(), f.getZ());
        if (c == null || !hold(mc, st -> THROW.contains(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).getPath()))) return false;
        if (action != null) action.stop(mc);
        GatherWalk.cancel();
        lookAt(p, on[0].getLocation());
        if (mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, on[0]).consumesAction()) { p.swing(InteractionHand.MAIN_HAND); note("  no way from the lava: shut it off at " + c[0] + " " + c[1] + " " + c[2]); }
        sealWait = 4;
        return true;
    }

    /** What to click on to put a block into the lava cell c: a full face in sight; null: none, or no block may go there (the build, the base, the player's own body). */
    private BlockHitResult sealFace(Minecraft mc, LocalPlayer p, BlockPos c) {
        if (GatherBridge.inBox(schem, origin, c, 0) || storage != null && storage.inBase(c.getX(), c.getZ(), 0)) return null;
        if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(c))) return null;
        Vec3 eye = p.getEyePosition();
        for (Direction d : Direction.values()) {
            BlockPos n = c.relative(d);
            BlockState s = mc.level.getBlockState(n);
            if (!s.isFaceSturdy(mc.level, n, d.getOpposite()) || s.getMenuProvider(mc.level, n) != null) continue;
            Vec3 hit = Vec3.atCenterOf(c).add(d.getStepX() * 0.5, d.getStepY() * 0.5, d.getStepZ() * 0.5);
            if (eye.distanceToSqr(hit) > 4.2 * 4.2) continue;
            BlockHitResult r = mc.level.clip(new net.minecraft.world.level.ClipContext(eye, hit.add(d.getStepX() * 0.05, d.getStepY() * 0.05, d.getStepZ() * 0.05),
                net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE, p));
            if (r.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK && r.getBlockPos().equals(n) && r.getDirection() == d.getOpposite()) return r;
        }
        return null;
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
        Map<String, Integer> g = watch != null ? NetherWatch.keep(goal) : then != null ? goal : withTemp(mc, have, Set.of("grass_block"));
        // (bulk: the way from the dig to the chests at the site may need a pillar, and every temporary block carried is in the goal)
        if (bulk != null && (bulk.carrying || depotGoal != null)) g = mcb.gather.bulk.LoadRule.spendable(g, mcb.gather.DirtShort.COUNT);
        Set<String> used = new HashSet<>();
        for (Step s : plan.steps()) {
            if (s instanceof Step.Gather ga) used.addAll(ga.anyOf());
            else if (s instanceof Step.Craft c) for (var slot : c.recipe().slots()) used.addAll(slot);
            else if (s instanceof Step.Smelt sm) { for (var slot : sm.recipe().slots()) used.addAll(slot); used.add(sm.fuel()); }
            else if (s instanceof Step.Harden h) for (var slot : h.recipe().slots()) used.addAll(slot);
            else if (s instanceof Step.Strip sp) used.add(sp.from());
        }
        scaffold.round(have, g, used);
        // (own walker) the same for its pillars and bridges, as an order and not a ban. All gathered: this is the way home, which the slack is for
        OwnWalk.homeward = plan.done();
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
        if (DEPOT_MORE && (siteFull || noDepot) && !gatheredAgain && !fits(mc.player, want) && handRest(want)) return null;
        List<Storage.Box> depots = new ArrayList<>();
        // (one an earlier run left at another site is a supply container like any other)
        for (Storage.Box b : storage.boxes) if (b.depot && !nearSite(b.pos)) b.depot = false;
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
        if (depotGoal == null && !noDepot && !restocking && !fits(mc.player, want)) {   // (the running build knows no chest put down now)
            int stacks = 0;
            for (var e : want.entrySet()) stacks += (e.getValue() + e.getKey().getDefaultMaxStackSize() - 1) / e.getKey().getDefaultMaxStackSize();
            int chests = Math.max(1, Math.min(4, (stacks + 26) / 27));
            depotGoal = new LinkedHashMap<>(Map.of("chest", chests));
            note("more than one load (" + stacks + " stacks): first " + chests + " chest(s) for the build site");
            return null;
        }
        return new HaulAction(want, null);
    }

    // ---- (-Dmcbc.depotGather) what is gathered for the build and does not fit in the bag goes to chests at the site; the build comes after

    /** At the start: the build's items do not fit in the bag, so the chests for the site come first. */
    private boolean chestsForGathered(Minecraft mc) {
        if (rounds != 1 || depotGoal != null || noDepot || restocking || then != null || watch != null || storage == null) return false;
        for (Storage.Box b : storage.boxes) if (b.depot && nearSite(b.pos)) return false;
        // (the build's own items; the temporary blocks stay in the bag, and a chest for a stack or three is a detour for nothing)
        Map<String, Integer> rest = new LinkedHashMap<>(goal);
        storage.held().supplyHas().forEach((k, n) -> rest.computeIfPresent(k, (x, v) -> v > n ? v - n : null));
        int slots = slotsToBring(mc.player, items(rest));
        if (slots < 4 || slots <= Chests.freeSlots(mc.player) - 3) return false;
        int chests = Math.min(12, (slots + 26) / 27);   // (what is beyond these is gathered into the bag, as far as it goes)
        depotGoal = new LinkedHashMap<>(Map.of("chest", chests));
        note("more to gather than one load (" + slots + " stacks): first " + chests + " chest(s) for the build site");
        return true;
    }

    /** The slots that what is not carried yet will take; 0 when it is less than two stacks' worth. A trip to the site's chests is for two stacks
     *  ({@link #bagFull}), so a chest for a door's few planks, slabs and stairs was made, set down and never used (seen: 323 ticks for 190). */
    static int slotsToBring(LocalPlayer p, Map<Item, Integer> want) {
        Map<Item, Integer> rest = new LinkedHashMap<>();
        double stacks = 0;
        for (var e : want.entrySet()) {
            int n = e.getValue() - count(p, e.getKey());
            if (n > 0) { rest.put(e.getKey(), n); stacks += n / (double) e.getKey().getDefaultMaxStackSize(); }
        }
        return stacks < 2 ? 0 : slotsFor(p, rest);
    }

    /** What the plan's crafts and smelts still use up: that stays in the bag (in the chest it would only be fetched out again). */
    private final Map<String, Integer> inputs = new java.util.HashMap<>();

    private static Map<String, Integer> inputsOf(List<Step> steps) {
        Map<String, Integer> out = new java.util.HashMap<>();
        for (Step s : steps) {
            if (s instanceof Step.Craft c) c.uses().forEach((k, n) -> out.merge(k, n, Integer::sum));
            else if (s instanceof Step.Smelt sm) { sm.uses().forEach((k, n) -> out.merge(k, n, Integer::sum)); out.merge(sm.fuel(), sm.fuelCount(), Integer::sum); }
        }
        return out;
    }

    /** The build's own items in the bag that can wait in a chest (not tools, not the temporary blocks, not what a craft needs). */
    private Map<Item, Integer> toDeposit(Minecraft mc) {
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (var e : items(goal).entrySet()) {
            Item i = e.getKey();
            if (i == Items.CHEST || new ItemStack(i).isDamageableItem()) continue;
            int temporary = planned == null ? 0 : planned.getOrDefault(GameFacts.id(i), 0) - goal.getOrDefault(GameFacts.id(i), 0);
            int n = count(mc.player, i) - (temporary > 0 ? temporary + 8 : 0) - inputs.getOrDefault(GameFacts.id(i), 0);
            if (n > 0) out.put(i, n);
        }
        return out;
    }

    /** No more than {@code spare} slots are free, the site has a chest, and taking the build's items there frees two slots or more. */
    private boolean bagFull(Minecraft mc, int spare) {
        if (siteFull || storage == null || depotGoal != null || watch != null || Chests.freeSlots(mc.player) > spare
                || storage.boxes.stream().noneMatch(b -> b.depot && b.usable())) return false;
        double stacks = 0;
        for (var e : toDeposit(mc).entrySet()) stacks += e.getValue() / (double) e.getKey().getDefaultMaxStackSize();
        // (a trip is for a load: two stacks' worth, or half a stack once the bag has one slot or none left and nothing more may be picked up;
        // for less it went back and forth with one cobblestone at a time)
        return stacks >= (Chests.freeSlots(mc.player) <= 1 ? 0.5 : 2);
    }

    private Action deposit(Minecraft mc) {
        if (mc.player.blockPosition().distSqr(home) > 40 * 40) { wentToSite = false; return new WalkToSite(); }
        List<Storage.Box> depots = new ArrayList<>();
        for (Storage.Box b : storage.boxes) if (b.depot && b.usable()) depots.add(b);
        load.clear();
        load.putAll(toDeposit(mc));
        note("the bag is nearly full: taking " + load + " to the site's chests");
        HaulAction a = new HaulAction(Map.of(), depots);
        a.alloc = new LinkedHashMap<>();
        a.sub = "deposit";
        return a;
    }

    /** No room to carry more to the site: the containers that hold build blocks become supply containers, so that the builder fetches
     *  from them itself. False when there is none to hand over (only what a craft needs is left, say). */
    private boolean handRest(Map<Item, Integer> want) {
        List<String> handed = new ArrayList<>();
        for (Storage.Box b : storage.boxes) {
            if (b.depot || b.supply || !b.usable() || want.keySet().stream().noneMatch(i -> goal.containsKey(GameFacts.id(i)) && b.count(i) > 0)) continue;
            b.supply = true;
            mcbc.SupplyBook.addOwn(b.pos);   // (handed over for this site only)
            handed.add(b.where());
        }
        if (handed.isEmpty()) return false;
        note("no room for more at the site: the builder fetches the rest from " + String.join(", ", handed));
        // (the builder wants all its temporary blocks in the bag when it starts, and spends some on the way to those containers:
        // one short was "not started")
        String temporary = goal.containsKey("dirt") ? "dirt" : goal.containsKey("cobblestone") ? "cobblestone" : null;
        if (temporary != null) { goal.merge(temporary, 8, Integer::sum); walkSlack.note(temporary, 8); }
        return true;
    }

    private static Map<Item, Integer> total(Map<Storage.Box, Map<Item, Integer>> alloc) {
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (var e : alloc.values()) for (var i : e.entrySet()) out.merge(i.getKey(), i.getValue(), Integer::sum);
        return out;
    }

    /** So close to the build box that the ground beside it can be read (GoHome). */
    private boolean nearBox(BlockPos p) {
        return Math.hypot(Mth.clamp(p.getX(), origin.getX(), origin.getX() + schem.sx - 1) - p.getX(), Mth.clamp(p.getZ(), origin.getZ(), origin.getZ() + schem.sz - 1) - p.getZ()) < 24;
    }

    boolean nearSite(BlockPos p) {
        return p.distSqr(home) <= 16 * 16;
    }

    /** What the plan can't get, less what a supply container the run could no longer open still holds (the builder fetches from those). */
    private Map<String, String> lost(Plan plan) {
        Map<String, String> out = new LinkedHashMap<>(plan.cannot());
        out.keySet().removeIf(k -> closedHolds(plan, k));
        return out;
    }

    /** Whether the supply containers the run could no longer open have all that {@code plan} is short of {@code k}. */
    private boolean closedHolds(Plan plan, String k) {
        if (storage == null) return false;
        int n = 0;
        for (Storage.Box b : storage.boxes) if (b.supply && b.read && b.skipped != null) n += b.count(GameFacts.item(k));
        return n > 0 && n >= plan.missing().getOrDefault(k, Integer.MAX_VALUE);
    }

    static final String OK = "ok", BUILD = "build", NO_HAND = "no free hand to open it with";
    /** -Dmcbc.furnaces=N: the most furnaces one smelt is shared over (1 = one, as before; at most 8). Never more than one in the base. */
    static int furnaces = Math.max(1, Math.min(8, Integer.getInteger("mcbc.furnaces", 8)));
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

    void say(String m) {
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
        if (restocking) {
            endRestock();
            // (a death or a lost world is the build's own business: it pauses or ends by its own rules)
            if (mc.player != null && mc.level != null && !mc.player.isDeadOrDying()) GatherBridge.stopBuild("could not get what the build ran out of: " + why);
        }
        boolean survey = state == State.SURVEY;
        endText = (survey ? "looking in the containers stopped: " : "gathering for " + name + " stopped: ") + why;
        endMs = System.currentTimeMillis();
        endGame = mcbc.GameTime.ms();
        note("FAIL " + why);
        mcbc.ClientRate.log("end");
        say(stopSay == null ? endText : "gathering for " + name + " stopped. " + stopSay);
        state = State.DONE;
        last = this;
        current = null;
        if (back != null) back.accept(why);
    }

    /** This run plans with the Nether ({@link GameFacts#netherPlanner}): something of the build is only there. */
    private boolean toNether;
    /** What the last trip of this build was sent for (item -> how many of it were wanted), and why it came home; null before one. */
    private Map<String, Integer> tripBefore;
    private String tripWhy;

    private mcb.gather.Planner base() { return huntless != null ? huntless : toNether ? facts.netherPlanner : facts.planner; }

    /**
     * The build's run ends here and a {@link NetherRun} takes over; back in the overworld the build is planned again with what the trip
     * brought. A trip that brought nothing of anything still wanted is not made a second time: the run stops and says why.
     */
    private void setOff(Minecraft mc, Step.Trip t) {
        if (then != null || watch != null || restocking) { fail(mc, "this takes a trip to the Nether for " + t.items() + ", and only a build sets out on one"); return; }
        if (mcb.gather.Special.inVain(List.of(t), tripBefore) != null) {
            fail(mc, "the Nether trip brought none of " + t.items() + (tripWhy == null ? "" : ": " + tripWhy));
            return;
        }
        Map<String, Integer> wants = new LinkedHashMap<>(), carried = carried(mc.player);
        t.items().forEach((k, n) -> wants.put(k, n + carried.getOrDefault(k, 0)));
        Map<String, Integer> sent = new LinkedHashMap<>(t.items());
        release(mc);
        endText = name + ": off to the Nether for " + t.items();
        endMs = System.currentTimeMillis();
        endGame = mcbc.GameTime.ms();
        note(endText);
        state = State.DONE;
        last = this;
        current = null;
        BlockPos keepFrom = origin, keepTo = origin.offset(schem.sx - 1, schem.sy - 1, schem.sz - 1);
        String why = NetherRun.forBuild(mc, wants, keepFrom, keepTo, brought -> resume(mc, sent, brought));
        if (why != null) say("gathering for " + name + " stopped: no trip to the Nether for " + sent + ": " + why);
    }

    /** Home from the trip ({@code why}: what sent it home early, or null): the build again. */
    private void resume(Minecraft mc, Map<String, Integer> sent, String why) {
        Preview p = prepare(mc, name, schem, origin, storage == null ? null : Storage.last());
        String refused = p.error() != null ? p.error() : p.run().cannotText().isEmpty() ? null : "can't get " + p.run().cannotText();
        if (refused != null) { say("gathering for " + name + " not taken up again after the Nether: " + refused); return; }
        // (said as soon as it is home: not after the obsidian for another portal has been made)
        Step.Trip vain = mcb.gather.Special.inVain(p.plan().steps(), sent);
        if (vain != null) { say("gathering for " + name + " stopped: the Nether trip brought none of " + vain.items() + (why == null ? "" : ": " + why)); return; }
        p.run().tripBefore = sent;
        p.run().tripWhy = why;
        p.run().startMs = startMs;
        p.run().start(mc);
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
        List<String> out = giveUpSupplies();
        if (out.isEmpty()) return false;
        gatheredAgain = true;
        if (recover != null) recover.forget();   // (what it gave up because those were to have it, it now has to get)
        note("the build could not start; the run gets itself what " + String.join(", ", out) + " was to give");
        ownerKeys.remember(mc);
        saved = GatherBaritone.Saved.apply(keep());
        scaffold.forget();
        BaseGuard.set(buildGuard);
        state = State.RUNNING;
        return true;
    }

    /** How often the run goes on by itself after a build paused for water, a fall or damage. */
    static final int MAX_AUTO_RESUMES = 6;
    /** In ticks: the shortest pause, how long it stands still before going on, and the longest walk back. */
    static final int PAUSE_TICKS = 40, STILL_TICKS = 10, WALK_BACK_TICKS = 20 * 40;
    int autoResumes, pauseTicks, stillTicks;
    private boolean walkingBack;
    private GatherBaritone.Saved pauseSaved;
    private float viewYaw = Float.NaN, viewPitch;
    /** Times the player's mouse has turned the view (not our steering: MouseHandler's own turns), and the count when last looked at. */
    private static int mouseMoves;
    private int mouseSeen = mouseMoves;

    /** From TacticalMouseMixin: the mouse turns the player. */
    public static void ownerMouse() { mouseMoves++; }

    private boolean mouseTurned() {
        if (mcbc.TacticalWatch.pose() != null) mouseSeen = mouseMoves;   // (watch mode: it moves the camera, as the keys do)
        return mcbc.Config.pauseOnOwnerInput && mouseMoves != mouseSeen;
    }

    /**
     * A gathered build that paused "in water", "falling (n blocks: it would hurt ...)" or "took damage": nobody is there to say
     * /mcbc resume. Out of water and standing, after a pause of 2 s (and a walk
     * back to the build's home for water and falls), the run resumes it, up to 6 times. Every other pause stays, and so does one
     * of these as soon as the player takes the controls, pauses or stops.
     */
    private void safetyResume(Minecraft mc) {
        String r = mcbc.McbcPort.pauseReason();
        if (mcbc.Care.on() && weak(r)) { healAndGoOn(mc, r); return; }
        boolean water = r != null && r.startsWith("in water"), fall = r != null && r.startsWith("falling"), dmg = r != null && r.startsWith("took damage");
        LocalPlayer p = mc.player;
        if (!(water || fall || dmg) || autoResumes >= MAX_AUTO_RESUMES || mcbc.McbcPort.resumeAsked() || p.isDeadOrDying()) { forgetPause(); return; }
        String owner = ownerKeys.pressed(mc);
        // (the mouse: also while we walk back and steer; the angles: whatever else turned a standing player)
        if (owner == null && (mouseTurned() || !walkingBack && turnedTheView(p))) owner = "you turned the view";
        if (owner != null) { forgetPause(); GatherBridge.holdBuild(owner); return; }
        pauseTicks++;
        if ((water || fall) && p.blockPosition().distSqr(home) > 2.5 * 2.5 && pauseTicks < WALK_BACK_TICKS) { walkBack(); return; }
        endSafetyWalk();
        boolean still = p.onGround() && !p.isInWater() && !GatherWalk.pathing() && mc.gui.screen() == null;
        stillTicks = still ? stillTicks + 1 : 0;
        if (pauseTicks < PAUSE_TICKS || stillTicks < STILL_TICKS) return;
        autoResumes++;
        note("the build paused (" + r.replaceAll("\\(.*", "").trim() + "); standing again, going on (" + autoResumes + " of " + MAX_AUTO_RESUMES + ")");
        forgetPause();
        GatherBridge.resumeBuild();
    }

    /** Pauses of a survival launch that pass by themselves: low health, hunger, damage. */
    private static boolean weak(String r) {
        String k = mcb.bot.SafetyRule.kind(r);
        return "health".equals(k) || "hungry".equals(k) || "damage".equals(k) || "lava_fire".equals(k) || "lava".equals(k) || "fire".equals(k);
    }
    /** The health a paused build goes on with, and how long it waits for it when nothing heals the player any more (ticks). */
    static final float HEALED = 14;
    static final int NO_HEAL_TICKS = 20 * 60;
    private int healT, noGainT, heals;
    private float healBest;

    /**
     * A gathered build paused for low health or hunger: it stood there for ever ("health low (7.2)", food below 18,
     * the bread in its pockets). Fighting and eating ({@link mcbc.Care}) go on in the pause; healed, or when no more healing comes,
     * the build goes on. Never while the player has the controls.
     */
    private void healAndGoOn(Minecraft mc, String r) {
        LocalPlayer p = mc.player;
        if (mcbc.McbcPort.resumeAsked() || p.isDeadOrDying()) { endErrand(mc); endCare(); forgetPause(); healT = 0; return; }
        String owner = ownerKeys.pressed(mc);
        if (owner == null && mouseTurned()) owner = "you turned the view";
        if (owner != null) { endErrand(mc); endCare(); forgetPause(); healT = 0; GatherBridge.holdBuild(owner); return; }
        if (lavaTick(mc)) return;
        if (healT++ == 0) { note("the build paused (" + r + "): resting"); healBest = p.getHealth(); noGainT = 0; pausedAt = p.blockPosition(); }
        if (careTick(mc)) return;
        if (p.getHealth() > healBest) { healBest = p.getHealth(); noGainT = 0; }
        noGainT++;
        boolean starving = p.getFoodData().getFoodLevel() <= mcbc.Config.minFood;
        boolean well = p.getHealth() >= HEALED && !starving && !p.isOnFire();
        if (healT < PAUSE_TICKS || !p.onGround() || mc.gui.screen() != null) return;
        if (!well) {
            // (nothing in the pockets heals it: it hunts, once in a while; with nothing to hunt either it goes on as it is. Standing here for
            // good helps nobody: seen at health 3.7, food 16, nothing to eat)
            if (errand != null || !canHeal(p) && mc.level.getGameTime() >= huntAfter && prey(mc) != null) { if (!huntErrand(mc)) noGainT = 0; return; }
            if (noGainT < NO_HEAL_TICKS && canHeal(p)) return;
            if (noGainT < 20 * 5) return;
        }
        // (after a hunt: back first, the builder plans from beside its build)
        // (a fight or a run moves it too. No way back without placing, a pig below a ledge: the run's own way home, which pillars. Resumed
        // from down there the build placed nothing: 0 of 56)
        boolean far = (hunted || p.blockPosition().distSqr(pausedAt) > 8 * 8) && p.blockPosition().distSqr(home) > 2.5 * 2.5;
        if (far && pauseTicks < CARE_BACK_TICKS) { pauseTicks++; walkBack(); return; }
        hunted = false;
        if (far) { note("  no way back to the build without placing: going back as after a gather"); healT = 0; comeBack(mc); return; }
        forgetPause();
        note("rested for " + healT / 20 + " s (health " + Math.round(p.getHealth()) + ", food " + p.getFoodData().getFoodLevel() + "): the build goes on (" + ++heals + ")");
        healT = 0;
        if (!well) say("going on weak: health " + Math.round(p.getHealth()) + ", food " + p.getFoodData().getFoodLevel() + ", nothing to eat");
        GatherBridge.resumeWeak(!well);
    }

    /** A hunt while the build is paused: nothing is broken or placed on the way, the build stands here. */
    private HuntAction errand;
    private boolean hunted;
    private BlockPos pausedAt;
    static final int CARE_BACK_TICKS = 20 * 15;

    /** One tick of it; false: it is over. */
    private boolean huntErrand(Minecraft mc) {
        if (errand == null) {
            errand = new HuntAction();
            hunted = true;
            endSafetyWalk();
            note("  " + errand + " while the build waits (food " + mc.player.getFoodData().getFoodLevel() + ", nothing to eat carried)");
            pauseSaved = GatherBaritone.Saved.apply(List.of());
            GatherBaritone.rules(false, false);
            BaseGuard.set(new BaseGuard(0, 0, 0, 0, true, null, null));
        }
        viewYaw = Float.NaN;
        if (errand.tick(mc) == null) return true;
        endErrand(mc);
        return false;
    }

    private void endErrand(Minecraft mc) {
        if (errand == null) return;
        errand.stop(mc);
        errand = null;
        BaseGuard.clear();
        if (pauseSaved != null) { pauseSaved.restore(); pauseSaved = null; }
    }

    /** As the builder's own rule (Job): the view moved while nothing of ours was steering. */
    private boolean turnedTheView(LocalPlayer p) {
        if (!mcbc.Config.pauseOnOwnerInput || GatherWalk.pathing()) { viewYaw = Float.NaN; return false; }
        if (Float.isNaN(viewYaw)) { viewYaw = p.getYRot(); viewPitch = p.getXRot(); return false; }
        return p.getYRot() != viewYaw || p.getXRot() != viewPitch;
    }

    /** Back to the build's home while the build is paused: nothing broken and nothing placed on the way, the build stands here. */
    private void walkBack() {
        if (!walkingBack) {
            walkingBack = true;
            pauseSaved = GatherBaritone.Saved.apply(List.of());
            GatherBaritone.rules(false, false);
            BaseGuard.set(new BaseGuard(0, 0, 0, 0, true, null, null));   // (the own walker asks the guard, not Baritone's settings)
        }
        if (!GatherWalk.walking() && pauseTicks % 40 == 1) GatherWalk.walkNear(home, 1);
        viewYaw = Float.NaN;
    }

    private void endSafetyWalk() {
        if (!walkingBack) return;
        walkingBack = false;
        try { GatherWalk.cancel(); } catch (RuntimeException | LinkageError e) { /* nothing */ }
        BaseGuard.clear();
        if (pauseSaved != null) { pauseSaved.restore(); pauseSaved = null; }
    }

    private void forgetPause() {
        endSafetyWalk();
        pauseTicks = stillTicks = 0;
        viewYaw = Float.NaN;
    }

    /** The run is walking the player back under a paused build (the pause key then holds it). */
    public boolean walkingBack() { return walkingBack; }

    /** How often a build that ran out of an item is fed again by the gathering run. */
    static final int MAX_RESTOCKS = 3;
    /** More fetches than that only while the build gets on between them, and never more than this. */
    static final int MAX_RESTOCKS_ON = 12;
    /** How much the build still needed, all items together, at the last fetch. */
    int needAtFetch;
    int restocks;
    boolean restocking;
    private boolean comingBack;
    private Map<String, Integer> fullGoal;

    /** The build paused while the run watches it: what the run may do about it by itself. */
    private void buildPaused(Minecraft mc) {
        String key = mcbc.McbcPort.restockKey();
        if (key == null || !mayFetch()) { safetyResume(mc); return; }
        if (mcbc.McbcPort.resumeAsked()) return;
        forgetPause();
        String owner = ownerKeys.pressed(mc);
        if (owner == null && mouseTurned()) owner = "you turned the view";
        if (owner != null) { GatherBridge.holdBuild(owner); return; }   // (the player has the controls: the pause is theirs now)
        startRestock(mc, key, mcbc.McbcPort.restockCount());
    }

    /**
     * The build paused "out of X: n more needed" (a block it placed was lost again: a glass it had to break to get out,
     * hand-broken stone that dropped nothing, ...). The run is not over: it gathers the n more as a small goal of its own,
     * walks back and lets the build go on, instead of waiting for an player who is not there.
     */
    private boolean mayFetch() {
        if (restocks < MAX_RESTOCKS) return true;
        int need = needNow();
        return restocks < MAX_RESTOCKS_ON && need > 0 && need < needAtFetch;
    }

    private static int needNow() { return mcbc.McbcPort.restockNeed().values().stream().mapToInt(Integer::intValue).sum(); }

    /**
     * What is carried and the build still needs stays carried: it is part of the fetch's goal, so nothing is crafted from
     * it or put down on the way. Its own numbers, not the first goal's: those count what stands in the box by now.
     */
    private void keepForBuild(Minecraft mc, String key) {
        Map<String, Integer> have = carried(mc.player);
        for (var e : mcbc.McbcPort.restockNeed().entrySet()) {
            int n = Math.min(e.getValue(), have.getOrDefault(e.getKey(), 0));
            if (n > 0 && !e.getKey().equals(key)) goal.put(e.getKey(), n);
        }
        // its temporary blocks too, as many as it wants at least
        int temp = mcbc.McbcPort.tempLeast();
        for (String k : GatherBridge.tempKinds(schem, grassText != null)) {
            int n = Math.min(temp, have.getOrDefault(k, 0));
            if (n > 0) { goal.merge(k, n, Integer::sum); temp -= n; }
        }
    }

    private void startRestock(Minecraft mc, String key, int n) {
        restocks++;
        needAtFetch = needNow();
        restocking = true;
        if (storage != null) addSupplies(mc, storage);   // (the builder has taken out of the site's chests since: the old counts covered it, and the run came back with nothing)
        fullGoal = new LinkedHashMap<>(goal);
        goal.clear();
        goal.put(key, n);
        keepForBuild(mc, key);
        if (recover != null) recover.forget();   // (a goal of its own: nothing tried for it yet)
        note("the build ran out of " + key + ": " + n + " more needed; gathering them first (" + restocks + " of " + MAX_RESTOCKS + ")");
        leaveBuild("gathering " + n + " " + key);
    }

    /** Back to a paused build with nothing to fetch: the end of a gather walks there (and pillars), then resumes it. */
    private void comeBack(Minecraft mc) {
        forgetPause();
        endCare();
        restocking = comingBack = true;
        fullGoal = new LinkedHashMap<>(goal);
        goal.clear();
        leaveBuild("back to the build");
    }

    private void leaveBuild(String what) {
        saved = GatherBaritone.Saved.apply(keep());
        scaffold.forget();   // (the player's scaffolding list was given back: the next round sets the run's again)
        guardUp();
        keepBox();
        mouseSeen = mouseMoves;
        action = null;
        sameFailures = 0; lastFailure = null;
        phase = what;
        state = State.RUNNING;
    }

    /** What the build ran out of can't be had (one of the few there were is lost): the rest is built without it, and the end names it. */
    private void goWithout(Plan plan) {
        stopSay = null;   // (the run goes on)
        note("can't get what the build ran out of: " + new java.util.TreeMap<>(plan.cannot()) + "; it goes on without it");
        // (only the item it was sent for: the goal also holds what the build still needs and is carried, see keepForBuild)
        String key = mcbc.McbcPort.restockKey();
        for (String k : goal.keySet()) { cannot.remove(k); if (k.equals(key) && plan.cannot().containsKey(k)) GatherBridge.goWithout(GameFacts.item(k)); }
        goal.clear();   // (nothing to get: back to the build)
    }

    /** While the run fetches, the build box is left as it is: nothing broken in it, nothing put into it. */
    private void keepBox() {
        BaseGuard.standing(p -> GatherBridge.inBox(schem, origin, p, 0));
    }

    private void endRestock() {
        if (!restocking) return;
        restocking = comingBack = false;
        goal.clear(); goal.putAll(fullGoal);
        BaseGuard.standing(null);
    }

    /** Gives up fetching without ending the run: it goes back to watching the build. */
    private void standDown(Minecraft mc) {
        release(mc);
        endRestock();
        state = State.BUILDING;
        phase = "building";
        note("the build no longer waits for the missing blocks: not fetching them");
    }

    /** The supply containers that were to give what the build is short of count as such no more; returns where they are. Bulk
     *  gathering's chests at the site stay what they are: the run filled them for the builder, and their content is more than
     *  one load, which cannot be carried as ordinary stock. */
    List<String> giveUpSupplies() {
        List<String> out = new ArrayList<>();
        for (Storage.Box b : storage.boxes) if (b.supply && b.usable() && !(b.depot && bulk != null)) {
            if (b.reached) b.supply = false; else b.skipped = "the build could not get to it";
            out.add(b.where());
        }
        return out;
    }

    private void finish(Minecraft mc) {
        endSafetyWalk();
        String verdict = mcbc.McbcPort.lastEndText();
        pass = verdict != null && verdict.contains(" - PASS");
        // (a creeper met or run from can leave the bot off the builder's map, where it writes the rest off "no way to place" (14 of 2,400 simulated
        // nights): walk back as after gathering and build what is missing)
        if (!pass && mcbc.Care.on() && backToBuild < BACK_TO_BUILD && !mc.player.isDeadOrDying() && offTheMap(mc.player.blockPosition())) {
            backToBuild++;
            note("  the build ended with blocks missing and the bot off its map (" + mc.player.blockPosition().toShortString() + "): back, and build again (" + backToBuild + " of " + BACK_TO_BUILD + ")");
            forgetPause();
            endCare();
            goal.clear();
            leaveBuild("back to the build");
            return;
        }
        endText = name + ": gathered in " + secs(buildStartMs - startMs) + ", built in " + secs(System.currentTimeMillis() - buildStartMs) + ". " + (verdict == null ? "" : verdict);
        endMs = System.currentTimeMillis();
        endGame = mcbc.GameTime.ms();
        note("END " + endText);
        mcbc.ClientRate.log("end");
        state = State.DONE;
        last = this;
        current = null;
    }

    static final int BACK_TO_BUILD = 3, MAP_MARGIN = 6;   // (the builder's map: the box and 6 round it, mcbc.Job)
    private int backToBuild;

    private boolean offTheMap(BlockPos p) {
        return p.getX() < origin.getX() - MAP_MARGIN || p.getX() >= origin.getX() + schem.sx + MAP_MARGIN || p.getZ() < origin.getZ() - MAP_MARGIN || p.getZ() >= origin.getZ() + schem.sz + MAP_MARGIN;
    }

    static String secs(long ms) { return String.format(Locale.ROOT, "%.0f s", ms / 1000.0); }

    private void release(Minecraft mc) {
        // (with the world gone a step's stop can fail; the rest still has to be given back)
        try { if (action != null) action.stop(mc); } catch (RuntimeException | LinkageError e) { McbcMod.LOG.warn("[mcbc] gather: stopping " + action, e); }
        action = null;
        endSafetyWalk();
        endErrand(mc);
        endCare();
        endLava(mc);
        if (surfaceT != 0) stopSurfacing(mc);
        BaseGuard.clear();
        try { GatherWalk.cancel(); } catch (RuntimeException | LinkageError e) { /* nothing */ }
        if (saved != null) { saved.restore(); saved = null; }
        if (mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
    }

    public void pause(Minecraft mc, String why) {
        if (state != State.RUNNING) return;
        endCare();
        endLava(mc);
        if (action != null) action.stop(mc);
        action = null;
        if (surfaceT != 0) stopSurfacing(mc);
        try { GatherWalk.cancel(); } catch (RuntimeException | LinkageError e) { /* nothing */ }
        // the player's hands are the player's: their own breaks in the base, their own Baritone settings (allowInventory alone
        // has Baritone sort the hotbar on every tick)
        pausedGuard = BaseGuard.active();
        if (pausedGuard != null) pausedGuard.climbDepth = 0;
        BaseGuard.clear();
        BaseGuard.standing(null);
        if (saved != null) { saved.restore(); saved = null; }
        state = State.PAUSED;
        pauseReason = why;
        note("paused: " + why);
        say("gathering paused (" + why + "). /mcbc resume or K carries on; /mcbc stop ends it.");
    }

    public void resume(Minecraft mc) {
        if (state != State.PAUSED) return;
        ownerKeys.remember(mc);
        saved = GatherBaritone.Saved.apply(keep());
        if (watch != null) GatherBaritone.explore(false);
        scaffold.forget();   // (the player's scaffolding list is back: the next round sets the run's again)
        BaseGuard.set(pausedGuard);
        if (bulk != null) bulk.unwatched();
        if (restocking) keepBox();
        mouseSeen = mouseMoves;
        state = State.RUNNING;
        note("resumed");
        say("gathering resumed");
    }

    public void stop(Minecraft mc, String why) {
        if (watch != null && NetherRun.current != null) { NetherRun.current.stop(mc, why); return; }   // (both: it ends this one)
        if (state == State.BUILDING) { endErrand(mc); endCare(); endSafetyWalk(); state = State.DONE; current = null; last = this; return; }
        endRestock();   // (the player's stop: the caller ends the paused build itself)
        fail(mc, why);
    }

    // ------------------------------------------------------------------------------------------------- for the tests

    /** For the run recorder: state, phase, rounds (tab-separated) of the current or last run, or null. */
    public static String recState() {
        if (NetherRun.shown() != null) return NetherRun.shown().recState();
        GatherRun r = current != null ? current : last;
        return r == null ? null : r.state.name() + "\t" + r.phase + "\t" + r.rounds;
    }

    public static Map<String, Object> describe() {
        if (NetherRun.shown() != null) return NetherRun.shown().describe();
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
        if (r.bulk != null) m.put("bulk", r.bulk.describe());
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
        m.put("log", new ArrayList<>(r.log.subList(Math.max(0, r.log.size() - 80), r.log.size())));   // (a copy: another thread writes it out)
        return m;
    }

    public State state() { return state; }

    /** A strip step is at work (it takes its own block back; else {@link StripYard#tick} does). */
    boolean stripping() { return state == State.RUNNING && action instanceof StripAction; }

    public Map<String, Integer> goal() { return goal; }

    // ---------------------------------------------------------------------------------------------------------- actions

    /** One step being done; tick returns null while busy, {@link #OK} when done, else why it failed. */
    abstract static class Action {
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

    /** A {@link Visit} for {@link Bulk}'s deposits. */
    Object visit(Storage.Box box) { return new Visit(box); }

    String visitTick(Object visit, Minecraft mc) { return ((Visit) visit).tick(mc); }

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
                    // (a container of bulk gathering's: still its own? Asked on the tick the menu would count as open)
                    if (bulk != null && openT >= 3 && m != p.inventoryMenu && m.containerId != menuId && Chests.isBoxMenu(m) && Answers.filled(m)) {
                        String doubt = bulk.doubt(box, mc, m);
                        if (doubt != null) return doubt;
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
            if (!storage.knowsNatural()) return null;
            if (v == null) {
                Storage.Box next = null;
                double bd = Double.MAX_VALUE;
                for (Storage.Box b : storage.boxes) {
                    if (!b.given || b.read || b.skipped != null) continue;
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
                    if (depotIx >= depots.size()) { note("  the site's chests are full; keeping " + trip); siteFull = true; sub = "done"; return null; }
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
        /** A cell elsewhere round the box, being walked to, when none is in reach from here. */
        BlockPos aim;
        int aimT;
        final Set<BlockPos> tried = new HashSet<>();

        /** (depotMore) Walks to where another chest could go. False when there is nowhere left to try. */
        private boolean elsewhere(Minecraft mc) {
            LocalPlayer p = mc.player;
            if (aim == null) {
                if (tried.size() >= 6) return false;
                double bd = Double.MAX_VALUE;
                for (int x = -3; x < schem.sx + 3; x++) for (int z = -3; z < schem.sz + 3; z++) for (int y = -1; y <= 2; y++) {
                    BlockPos c = origin.offset(x, y, z);
                    double d = c.distSqr(p.blockPosition());
                    if (d < bd && d > 4 && !tried.contains(c) && siteCell(mc, c, true)) { bd = d; aim = c; }
                }
                if (aim == null) return false;
                aimT = 0;
            }
            if (aimT == 0 || (!GatherWalk.walking() && aimT % 40 == 0)) GatherWalk.walkNear(aim, 2);
            boolean there = p.getEyePosition().distanceTo(Vec3.atCenterOf(aim)) <= 3.5 && !p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(aim));
            if (++aimT > 1 && there || aimT > 20 * 15) { GatherWalk.cancel(); tried.add(aim); aim = null; }
            return true;
        }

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
                    spot = aim == null ? placeSpot(mc, true) : null;
                    if (spot == null) {
                        if (DEPOT_MORE && elsewhere(mc)) return null;
                        if (placed > 0) { note("  only " + placed + " of " + need + " chests could be put down at the site"); depotGoal = null; return OK; }
                        if (DEPOT_MORE && dropDepot("no room for a chest by the build site")) return OK;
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
                        mcbc.SupplyBook.addOwn(spot);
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
        /** The blocks the tree scan looks for: {@link #blocks}, and for leaves the logs of their trees. */
        final List<Block> trunkBlocks = new ArrayList<>();
        /** Leaves ({@link Sources#SHEARED}): the one being sheared from where the bot stands. */
        final boolean sheared;
        BlockPos shearPos;
        int shearT;
        /** What is looked for, in notes: the block ("oak_log"), or "any_log". */
        final String what;
        int target, best, lastGain, retries, idle, refusedAt, leaveT, way;
        /** A chance drop it is walking to, for how long, and the ones it could not get (entity ids). */
        net.minecraft.world.entity.item.ItemEntity drop;
        BlockPos dropAim;
        int dropT;
        final Set<Integer> dropsLeft = new HashSet<>();
        /** The lowest it has stood in this step: digging down to a deep ore counts as getting somewhere. */
        int lowestY = Integer.MAX_VALUE;
        String sub;
        /** The farm it walks away from; null: the base. */
        mcb.gather.Farm leaving;
        java.util.Set<BlockPos> never;
        private int zoneRefusals;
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
        /** Webs to cut (-Dmcbc.webs=on): looked up like the trees, but deep down. */
        final boolean web;
        /** Hay bales to take (unless -Dmcbc.hay=off): looked up like the trees, in villages. */
        final boolean hay;
        double anchorX = Double.NaN, anchorZ;
        /** The fastest carried tool, that the planner counts on (only with {@link Planner#digSpeeds}); null: none, too small a dig for it, or the switch is off. */
        String with;

        GatherAction(Step.Gather g) {
            this.g = g;
            this.what = g.anyKind() ? g.label() : g.source().blocks().get(0);
            this.web = mcb.gather.Sources.web(g.source());
            this.hay = mcb.gather.Sources.hay(g.source());
            for (String i : g.anyOf()) { Item it = GameFacts.item(i); if (it != Items.AIR) items.add(it); }
            for (String b : g.source().blocks()) { Block bl = GameFacts.block(b); if (bl != null) blocks.add(bl); }
            sheared = Sources.SHEARED.contains(g.source().item());
            if (!sheared) trunkBlocks.addAll(blocks);
            else for (String b : g.source().blocks()) { String log = Sources.trunkOf(b); if (log != null) trunkBlocks.add(GameFacts.block(log)); }
        }

        /** A column outside the base: towards the build site if that is outside, else away from the base's middle. */
        int[] leaveSpot(Minecraft mc) { return leaveSpot(mc, escapes); }

        /** {@code escapes}: a quarter turn and 24 blocks farther for each. */
        int[] leaveSpot(Minecraft mc, int escapes) {
            if (storage == null && leaving == null) {   // (no base known: it was the half-built box that was refused)
                double dx = mc.player.getX() - origin.getX() - schem.sx / 2.0, dz = mc.player.getZ() - origin.getZ() - schem.sz / 2.0, len = Math.max(1, Math.sqrt(dx * dx + dz * dz));
                return new int[] {(int) Math.round(mc.player.getX() + dx / len * 24), (int) Math.round(mc.player.getZ() + dz / len * 24)};
            }
            int x0 = leaving == null ? storage.x0 : leaving.x0(), x1 = leaving == null ? storage.x1 : leaving.x1();
            int z0 = leaving == null ? storage.z0 : leaving.z0(), z1 = leaving == null ? storage.z1 : leaving.z1();
            double cx = (x0 + x1) / 2.0, cz = (z0 + z1) / 2.0;
            double dx, dz;
            if (!within(home.getX(), home.getY(), home.getZ())) { dx = home.getX() - cx; dz = home.getZ() - cz; }
            else { dx = mc.player.getX() - cx; dz = mc.player.getZ() - cz; }
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len < 1) { dx = 1; dz = 0; len = 1; }
            dx /= len; dz /= len;
            for (int i = 0; i < escapes; i++) { double t0 = dx; dx = -dz; dz = t0; }   // a quarter turn per escape
            double half = Math.max(x1 - x0, z1 - z0) / 2.0;
            double dist = half * 1.42 + 16 + 24 * escapes;
            return new int[] {(int) Math.round(cx + dx * dist), (int) Math.round(cz + dz * dist)};
        }

        /** Within 8 of the area being left: the farm {@link #leaving}, else the base (sideways). */
        private boolean within(int x, int y, int z) {
            return leaving != null ? leaving.near(x, y, z, 8) : storage.inBase(x, z, 8);
        }

        @Override String tick(Minecraft mc) {
            String r = step(mc);
            if (r != null || locating || seeding || "leave".equals(sub)) letGo(mc);   // (something else has the bot now)
            if (r != null && shearPos != null) stopShearing(mc);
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
                boolean in = leaving != null ? within(p.getBlockX(), p.getBlockY(), p.getBlockZ()) : storage != null && storage.inBase(p.getX(), p.getY(), p.getZ(), 8);
                boolean out = !in && (escapes == 0 || Math.abs(p.getX() - spot[0]) + Math.abs(p.getZ() - spot[1]) < 12);
                if (out) { GatherWalk.cancel(); sub = "mine"; t = 0; return null; }
                if (leaveT++ == 0 || (!GatherWalk.walking() && leaveT % 40 == 0)) GatherWalk.walkXZ(spot[0], spot[1]);
                if (leaveT > 20 * 120) return "could not walk out of the base";
                return null;
            }
            // leaves: shears on the hotbar, not in its last slot (Baritone swaps throwaway blocks into that one)
            if (sheared && t > 0 && t % 20 == 0) shearsToHotbar(mc);
            if (t++ == 0) {
                if (sheared) shearsToHotbar(mc); else toolToHotbar(mc, g.source().tools());
                offHotbar(mc, mcb.gather.Sources.wrongTools(g.source()));
                if (facts != null && facts.planner.digSpeeds != null) with = facts.planner.digSpeeds.worthHolding(g.source(), g.count(), carried(p).keySet());
                stashSpoilers(mc, g.source());
                refusedAt = BaseGuard.refused();
                lastGain = t;
                never = watch != null ? watch.never() : baseBlocks(mc);
                if (watch == null && !OwnWalk.placedCells().isEmpty()) { never = new java.util.HashSet<>(never); never.addAll(OwnWalk.placedCells()); }   // (own walker: its pillars and bridges stay; mined back they are put down again on the next way home, a loop)
                if (restocking) never.addAll(builtBlocks(mc));
                if (sheared && watch == null) leaveBoxLeaves(mc, never);
                int base = watch != null ? 0 : never.size();
                int wet = underWater(mc, never);
                if (wet > 0) note("  " + wet + " " + g.source().blocks().get(0) + " under water left out of mining (Baritone does not mine it there)");
                GatherMine.items(items);
                if (!GatherMine.mine(blocks, never)) note("  (could not hand Baritone the base's blocks to leave alone; the base guard still refuses them)");
                else if (base > 0) note("  " + base + " " + what + "-like blocks of the base left out of mining");
                phase = toString();
                return null;
            }
            if (now >= target) { GatherWalk.cancel(); return OK; }
            if (bulk != null && now > target - g.count() && bulk.full(p)) { GatherWalk.cancel(); note("  inventory full: stopping at " + now + " " + what); return OK; }
            if (DEPOT_GATHER && bulk == null && bagFull(mc, 1)) { GatherWalk.cancel(); return OK; }   // (the next round takes it to the site, then goes on)
            // the tool broke: Baritone goes on mining the stone with a bare hand, which drops nothing, and the step
            // never ends (the planner only makes the next tool between steps): end it, the next plan makes the tool
            if (!g.source().tools().isEmpty() && !carriesAny(p, g.source().tools())) {
                GatherWalk.cancel();
                note("  no " + String.join("/", g.source().tools().subList(0, Math.min(2, g.source().tools().size()))) + (g.source().tools().size() > 2 ? "/..." : "") + " left (it broke): the plan makes one, then goes on with " + what);
                return OK;
            }
            // the last fast tool broke: not the rest of a big dig with a slower one or by hand, the next plan weighs a new one
            if (with != null && count(p, GameFacts.item(with)) == 0) {
                GatherWalk.cancel();
                note("  the " + with + " broke: planning the rest of the " + what + " again");
                return OK;
            }
            // Baritone takes axes and shovels from the hotbar only. The own miner, the own walker and handMine take theirs from the whole
            // inventory, when they begin a block: no swap while one of them has the bot, it could take the tool out of the hand
            if (with != null && t % 20 == 2 && handPos == null && !OwnMine.active() && !GatherWalk.walking() && GatherBaritone.mining()) keepOnHotbar(mc, with);
            if (now > best) { best = now; lastGain = t; arrived = null; }   // (the trunk it stands at gave logs)
            // (deep ores) 120 blocks of shaft or staircase take 2-5 minutes with no item: a new depth counts as a gain
            boolean deep = mcb.gather.Sources.DEEP.contains(g.source().item()) || mcb.gather.Sources.CAVE.contains(g.source().item()) || mcb.gather.Sources.web(g.source());
            if (deep && p.getBlockY() <= lowestY - 3) { lowestY = p.getBlockY(); lastGain = t; }
            // gravel dug for flint is on the way to it
            int by = g.item().equals("flint") ? count(p, Items.GRAVEL) : 0;
            if (by > way) lastGain = t;
            way = Math.max(way, by);
            if (watch != null) {
                if (scout(mc)) return null;
                if (BaseGuard.refused() > refusedAt) {   // (a block of the shell on Baritone's way: it plans by kind, not by place)
                    refusedAt = BaseGuard.refused();
                    if (++escapes > 3) return "Baritone keeps going for the shell";
                    note("  Baritone went for the shell at " + BaseGuard.lastRefused().toShortString() + " (refused)");
                    lookFrom(mc);
                    return null;
                }
            }
            if (BaseGuard.refused() > refusedAt) {
                // Baritone went for a block of the base: stop, and gather further out
                letGo(mc);
                GatherWalk.cancel();
                BlockPos at = BaseGuard.lastRefused();
                if (chestNear(at) && (storage == null || !storage.inBase(at.getX(), at.getZ(), 0))) {
                    // beside a container the run did not reach, not in a base: leave that block out and mine on
                    if (++zoneRefusals > 20) return "it keeps going for blocks beside a container the run did not reach";
                    note("  " + mc.level.getBlockState(at).getBlock().getName().getString() + " at " + at.toShortString() + " is beside a container the run did not reach (refused): left alone");
                    never.add(at);
                    refusedAt = BaseGuard.refused();
                    GatherMine.mine(blocks, never);
                    return null;
                }
                escapes++;
                BlockPos no = BaseGuard.lastRefused();
                leaving = BaseGuard.farmNear(no, 0);
                String whose = leaving == null ? "the base's own" : "the farm " + leaving.name() + "'s";
                note("  Baritone went for " + whose + " " + mc.level.getBlockState(no).getBlock().getName().getString() + " at " + no.toShortString() + " (refused); going further out");
                if (escapes > 3) return "Baritone keeps going for " + whose + " blocks";
                sub = "leave";
                spot = leaveSpot(mc);
                leaveT = 0;
                return null;
            }
            // where it has been: "not moving" = less than 3 blocks sideways in the time asked about
            if (Double.isNaN(anchorX) || Math.abs(p.getX() - anchorX) + Math.abs(p.getZ() - anchorZ) > 3) { anchorX = p.getX(); anchorZ = p.getZ(); movedT = t; }
            if (shearInReach(mc)) { idle = 0; return null; }
            if (locateStep(mc)) return null;
            if (seedStep(mc)) return null;
            if (pickUp(mc)) return null;
            if (handPos != null || (p.isInWater() && t - lastGain > 20 * 30 && t % 20 == 0)) { if (handMine(mc)) return null; }
            if (!GatherMine.mining()) {
                if (++idle > 40) {
                    if (watch != null && retries >= 2 && lookFrom(mc)) return null;
                    if (retries >= 4 && best <= target - g.count() && startLocate(mc, "Baritone found no " + what + " to mine")) { idle = 0; return null; }
                    // (seen: 1 sand short, the near sand under water and left out of mining: Baritone found none,
                    // and the seed map - asked only after 45 s with none in sight - never came, as this round ends
                    // first; thrice, then the run ended) Baritone found none: the seed map now, even with some in sight
                    if (retries >= 4 && !seedDone && !seeding && SeedMap.knows(mc, g.source().blocks())) { seedForce = true; idle = 0; retries = 0; return null; }
                    if (++retries > 4) {
                        if (best > target - g.count()) return OK;
                        // the way out of the base led to land with none of it to be found (Baritone looks at the nearest
                        // ones first, and those are the base's): out again another way, before the run gives up
                        if (watch != null || storage == null || !storage.hasBase || never == null || never.isEmpty() || escapes >= 3) return "Baritone found no " + what + " to mine";
                        escapes++;
                        note("  no " + what + " found out here; leaving the base another way");
                        letGo(mc);
                        sub = "leave";
                        spot = leaveSpot(mc);
                        leaveT = retries = idle = 0;
                        return null;
                    }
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

        /** In the Nether: the place it walks to, to look for the blocks from there, and for how long. */
        BlockPos scoutTo;
        int scoutT;

        /** Off to the next such place; false when there is none left (Baritone is told to mine again from here). */
        boolean lookFrom(Minecraft mc) {
            GatherWalk.cancel();
            idle = scoutT = 0;
            scoutTo = watch.nextSpot(mc);
            if (scoutTo == null) { GatherMine.mine(blocks, never); return false; }
            retries = 0;
            note("  looking for " + what + " from " + scoutTo.toShortString());
            GatherWalk.walkNear(scoutTo, 3);
            return true;
        }

        /** True while it walks there (45 s at most; then Baritone mines from wherever that is). */
        boolean scout(Minecraft mc) {
            if (scoutTo == null) return false;
            if (++scoutT < 20 * 45 && (scoutT < 10 || GatherWalk.walking())) return true;
            GatherWalk.cancel();
            scoutTo = null;
            GatherMine.mine(blocks, never);
            return false;
        }

        /**
         * True while the tree scan is in charge (looking trunks up or walking to one); false = Baritone mines. Asked
         * right away when no log is in sight (the client may see only 2 chunks), after 40 s without a log while
         * standing still (Baritone stuck, in water or a pit), after 90 s without a log, or when Baritone gives up.
         * At most 4 scans per gather step; after that, or with no trunk found, the seed map and Baritone as before.
         */
        boolean locateStep(Minecraft mc) {
            if (!locating) {
                if (t % 20 != 2 || scans >= 4 || !TreeScan.available(mc, trunkBlocks)) return false;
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
                String kind = web || hay ? "place" : "trunk";
                note("  tree scan: " + (trunks.isEmpty() ? "no " + what + " " + kind + (web ? " under land in the " + TreeScan.MAX_CHUNKS + " nearest chunks" : hay ? " in " + TreeScan.MAX_CHUNKS + " chunks, villages first" : " within " + TreeScan.RADIUS + " blocks") : trunks.size() + " " + kind + "s, nearest " + trunks.get(0)));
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
                trunkLimit = 20 * (45 + (int) Math.sqrt(Math.pow(p.getX() - tr.pos().getX(), 2) + Math.pow(p.getZ() - tr.pos().getZ(), 2)) / 2 + (web ? 3 * Math.abs(p.getBlockY() - tr.pos().getY()) : 0));   // (a web: time to dig down to it)
                note("  walking to the " + what + " trunk " + tr);
                phase = "walking to a " + (web ? "mineshaft" : hay ? "village" : "tree") + " for " + g.label();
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
            if (locating || scans >= 4 || !TreeScan.available(mc, trunkBlocks)) return false;
            scans++;
            locating = true;
            // looking again after standing at a trunk with no log to show for it: that tree (and its neighbours) is out of reach
            if (arrived != null && scans > 1) { unreachable.add(arrived); arrived = null; }
            // stuck where it stands (in water, in a pit) with logs in reach that Baritone cannot get: the trees here are out of reach
            if (why.contains("not moving")) unreachable.add(mc.player.blockPosition());
            List<BlockPos> far = new ArrayList<>(unreachable);
            List<mcb.gather.Farm> farms = FarmStore.kept();
            trunks = null;
            trunkIdx = -1;
            scanWait = 0;
            scanAt = System.nanoTime();
            scanGame = mcbc.GameTime.ms();
            GatherWalk.cancel();
            treeQ = TreeScan.find(mc, trunkBlocks, mc.player.blockPosition(), tried,
                q -> storage != null && storage.hasBase && storage.inBase(q.getX(), q.getZ(), 4) || chestNear(q) || mcb.gather.Farm.at(farms, q.getX(), q.getY(), q.getZ()) != null
                    || far.stream().anyMatch(u -> Math.abs(u.getX() - q.getX()) + Math.abs(u.getZ() - q.getZ()) <= 16));
            note("  " + why + ": looking for " + (web ? "webs" : hay ? "hay" : "trees") + " in the world (scan " + scans + ")");
            phase = "looking for " + (web ? "webs" : hay ? "hay" : "trees") + " for " + g.label();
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
                if (storage != null && storage.inBase(q.getX(), q.getZ(), 0) || BaseGuard.farmNear(q, 0) != null) continue;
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
                if (!blocks.contains(mc.level.getBlockState(q).getBlock()) || (never != null && never.contains(q)) || BaseGuard.farmNear(q, 0) != null) continue;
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
            if (handPos != null || !sheared && !mcb.gather.Sources.CHANCE.contains(g.source().item())) return false;
            if (drop == null) {
                if (t % 20 != 10) return false;
                double bd = Double.MAX_VALUE;
                for (var e : mc.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, mc.player.getBoundingBox().inflate(10, 5, 10))) {
                    double d = e.distanceToSqr(mc.player);
                    // (one still falling out of the canopy would put the goal in mid-air: wait for it to land)
                    if (d < bd && (e.onGround() || e.isInWater()) && !dropsLeft.contains(e.getId()) && items.contains(e.getItem().getItem())
                        && (storage == null || !storage.inBase(e.getX(), e.getZ(), 0)) && BaseGuard.farmNear(e.blockPosition(), 0) == null) { drop = e; bd = d; }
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

        /**
         * True while it shears a wanted leaf in reach from where it stands. Leaves hang in the canopy, where Baritone finds
         * no path to stand in or under them (it blacklists one after the other without moving): it, or the own miner,
         * only has to bring the bot to a tree. In reach and nothing solid between ({@link #reachableWanted}).
         */
        boolean shearInReach(Minecraft mc) {
            if (!sheared || handPos != null || drop != null || locating || seeding) return false;   // (a walk to a tree or a biome is not broken off)
            LocalPlayer p = mc.player;
            if (shearPos != null && (!blocks.contains(mc.level.getBlockState(shearPos).getBlock()) || shearT > 40)) {
                // (broken: the next one at once. Not broken in 2 s: left alone for the rest of the step)
                if (blocks.contains(mc.level.getBlockState(shearPos).getBlock())) {
                    if (never == null) never = new HashSet<>();
                    never.add(shearPos);
                }
                mc.gameMode.stopDestroyBlock();
                shearPos = reachableWanted(mc);
                shearT = 0;
                if (shearPos == null) { GatherMine.mine(blocks, never == null ? java.util.Set.of() : never); return false; }
            }
            if (shearPos == null) {
                if (t % 5 != 0 || !(p.onGround() || p.isInWater()) || !carriesAny(p, g.source().tools())) return false;
                shearPos = reachableWanted(mc);
                if (shearPos == null) return false;
                GatherWalk.cancel();
                shearT = 0;
            }
            shearT++;
            if (!hold(mc, st -> st.is(Items.SHEARS))) { shearsToHotbar(mc); return true; }
            Vec3 c = Vec3.atCenterOf(shearPos);
            lookAt(p, c);
            mc.gameMode.continueDestroyBlock(shearPos, facing(p, shearPos));
            p.swing(InteractionHand.MAIN_HAND);
            return true;
        }

        /** A leaves build begun before has leaves standing in its box: not gathered back. */
        void leaveBoxLeaves(Minecraft mc, Set<BlockPos> out) {
            if (schem == null) return;
            for (BlockPos q : BlockPos.betweenClosed(origin, origin.offset(schem.sx - 1, schem.sy - 1, schem.sz - 1)))
                if (blocks.contains(mc.level.getBlockState(q).getBlock())) out.add(q.immutable());
        }

        void stopShearing(Minecraft mc) {
            mc.gameMode.stopDestroyBlock();
            shearPos = null;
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
            if (restocking) never.addAll(builtBlocks(mc));
            underWater(mc, never);
            GatherMine.mine(blocks, never);
            phase = toString();
            lastGain = t;
            return false;
        }

        /** Never to be mined: the base's own blocks, and sand and the like under water (see {@link #underWater}). */
        boolean leftOut(Minecraft mc, BlockPos q) {
            if (never != null && never.contains(q) || chestNear(q)) return true;
            if (BaseGuard.farmNear(q, 0) != null) return true;
            if (storage != null && storage.hasBase && q.getX() >= storage.x0 && q.getX() <= storage.x1 && q.getZ() >= storage.z0
                && q.getZ() <= storage.z1 && q.getY() >= storage.yLo && q.getY() <= storage.yHi) return true;
            return mc.level.getBlockState(q).getBlock() instanceof net.minecraft.world.level.block.FallingBlock
                && wetOnTop(mc.level, q);
        }

        /** Water on the block, or (SAND_COLUMN) on the pile of falling blocks it lies in: sand three deep under a lake is under water too. */
        static boolean wetOnTop(net.minecraft.world.level.BlockGetter level, BlockPos q) {
            BlockPos.MutableBlockPos a = new BlockPos.MutableBlockPos(q.getX(), q.getY() + 1, q.getZ());
            while (SAND_COLUMN && level.getBlockState(a).getBlock() instanceof net.minecraft.world.level.block.FallingBlock) a.move(0, 1, 0);
            return level.getFluidState(a).is(net.minecraft.tags.FluidTags.WATER);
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

        /** The blocks of this kind in the base (around its containers' heights) and in the named farms: never mined. */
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
            BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
            int n = 0;
            for (int x = -48; x <= 48; x++) for (int z = -48; z <= 48; z++) for (int y = -24; y <= 24; y++) {
                q.set(p.getX() + x, p.getY() + y, p.getZ() + z);
                if (!blocks.contains(mc.level.getBlockState(q).getBlock())) continue;
                if (wetOnTop(mc.level, q) && out.add(q.immutable())) n++;
            }
            return n;
        }

        /** What stands in the build box of the kinds this step mines (a restock: the build is partly up). */
        java.util.Set<BlockPos> builtBlocks(Minecraft mc) {
            java.util.Set<BlockPos> out = new HashSet<>();
            for (BlockPos q : BlockPos.betweenClosed(origin, origin.offset(schem.sx - 1, schem.sy - 1, schem.sz - 1)))
                if (blocks.contains(mc.level.getBlockState(q).getBlock())) out.add(q.immutable());
            return out;
        }

        java.util.Set<BlockPos> baseBlocks(Minecraft mc) {
            java.util.Set<BlockPos> out = new HashSet<>();
            Set<Block> kinds = new HashSet<>(blocks);
            for (mcb.gather.Farm f : FarmStore.kept())
                for (BlockPos fq : BlockPos.betweenClosed(f.x0(), f.y0(), f.z0(), f.x1(), f.y1(), f.z1()))
                    if (kinds.contains(mc.level.getBlockState(fq).getBlock())) out.add(fq.immutable());
            BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
            for (var e : zoneBlocks.entrySet()) if (kinds.contains(e.getValue())) out.add(e.getKey());
            if (storage == null || !storage.hasBase) return out;
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (Storage.Box b : storage.boxes) { lo = Math.min(lo, b.pos.getY()); hi = Math.max(hi, b.pos.getY()); }
            lo = Math.max(mc.level.getMinY(), storage.yLo);
            hi = Math.min(mc.level.getMaxY(), storage.yHi);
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

        BlockPos find(Minecraft mc) { return findStation(mc, station, STATION_R); }

        /** Null while getting the station open; OK once open; else a failure. */
        String open(Minecraft mc) {
            LocalPlayer p = mc.player;
            switch (sub) {
                case "find" -> {
                    pos = find(mc);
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
                    // (the site in the zone of a container the survey could not reach: no table may stand there either, so out of the zone)
                    if (walkT++ == 0) {
                        int[] out = chestNear(home) ? chests.clearColumn(home.getX(), home.getZ(), 2) : null;
                        if (out != null) note("  no room for a " + GameFacts.id(station.asItem()) + " beside a guarded chest: out to " + out[0] + " " + out[1]);
                        GatherWalk.walkXZ(out == null ? home.getX() : out[0], out == null ? home.getZ() : out[1]);
                    }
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
                    // the own walker counts up to 2.5 sideways and 3 up or down as arrived: on a ledge over the station that is out of reach, and it
                    // was sent to the same goal for 40 s (seen: 550 times). Once there and still out of reach: right up to it
                    boolean over = OwnWalk.ON && walkT > 0 && Math.hypot(pos.getX() + 0.5 - p.getX(), pos.getZ() + 0.5 - p.getZ()) < 3.5 && Math.abs(p.getY() - pos.getY()) < 3.5;
                    if (walkT++ == 0 || !GatherWalk.walking()) { if (over) GatherWalk.walkNear(pos, 1); else GatherWalk.walkInReach(pos); }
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

    /**
     * (unless -Dmcbc.carve=off) Sets a pumpkin down outside the base, cuts it with the shears and gathers it, one after the other. Setting it down and
     * walking to it is {@link StationAction#open}, breaking it and picking it up a {@link GatherAction} of its own.
     */
    private final class CarveAction extends StationAction {
        final Step.Craft c;
        int done, cutT = -1, leaveT;
        /** Where it walks to, out of the base (null: it does not), and how many quarter turns from the first way out. */
        int[] out;
        int turns;
        GatherAction mine;

        CarveAction(Step.Craft c) { super(Blocks.PUMPKIN); this.c = c; }

        private GatherAction gather() {
            return new GatherAction(new Step.Gather(c.recipe().output(), 1, new mcb.gather.Source(c.recipe().output(), List.of(c.recipe().output()), List.of(), 1)));
        }

        private int[] wayOutOfBase(Minecraft mc) {
            return gather().leaveSpot(mc, escapes + turns);
        }

        /** Out of the base another way, a quarter turn on; false: all four tried. */
        private boolean turn(Minecraft mc) {
            if (turns >= 3) return false;
            turns++;
            sub = "find";
            leaveT = 0;
            out = wayOutOfBase(mc);
            note("  no place to cut a pumpkin: another way out of the base, to " + out[0] + " " + out[1]);
            return true;
        }

        @Override boolean isOpen(AbstractContainerMenu m) { return false; }

        @Override String tick(Minecraft mc) {
            t++;
            LocalPlayer p = mc.player;
            if (mine != null) {
                String r = mine.tick(mc);
                if (r == null || !r.equals(OK)) return r;
                mine.letGo(mc);
                mine = null;
                cutT = -1;
                sub = "find";
                return ++done >= c.times() ? OK : null;
            }
            // (in the base the guard lets nothing be broken: the pumpkin would stay there)
            boolean in = storage != null && storage.hasBase && storage.inBase(p.getX(), p.getY(), p.getZ(), 8);
            if (cutT < 0 && sub.equals("find") && (in || out != null)) {
                if (out == null) out = wayOutOfBase(mc);
                boolean there = Math.abs(p.getX() - out[0]) + Math.abs(p.getZ() - out[1]) < 12;
                if (in || turns > 0 && !there && (t % 10 != 0 || placeSpot(mc, false) == null)) {
                    if (leaveT % 100 == 0 || leaveT % 20 == 0 && !GatherWalk.walking()) GatherWalk.walkXZ(out[0], out[1]);
                    if (++leaveT <= 20 * 60) return null;
                    return turn(mc) ? null : "could not walk out of the base to cut a pumpkin";
                }
                GatherWalk.cancel();
                out = null;
                leaveT = 0;
            }
            if (cutT < 0) {
                if (!sub.equals("open")) {
                    if (storage != null && storage.hasBase) roamed = true;   // (not back home: that is in the base)
                    String r = open(mc);
                    // (seen: the way out ended in the sea, thrice the same) no ground here: another way out of the base
                    return OK.equals(r) || r != null && r.startsWith("no room") && storage != null && storage.hasBase && turn(mc) ? null : r;
                }
                cutT = 0;
            }
            BlockState s = mc.level.getBlockState(pos);
            if (s.is(Blocks.CARVED_PUMPKIN)) { placedStations.remove(pos); mine = gather(); return null; }
            if (!s.is(station)) { cutT = -1; sub = "find"; return null; }   // (gone: another one)
            if (!hold(mc, st -> st.is(Items.SHEARS))) return "no shears carried";
            if (cutT++ == 2) useOn(mc, pos, facing(p, pos));   // (the swap onto the hotbar reaches the server first)
            return cutT > OPEN_WAIT + Answers.LATE ? "the pumpkin was not cut" : null;
        }

        @Override void stop(Minecraft mc) {
            if (mine != null) mine.stop(mc);
            super.stop(mc);
        }

        @Override void letGo(Minecraft mc) { if (mine != null) mine.letGo(mc); }

        @Override boolean breakInBase() { return mine != null && mine.breakInBase(); }

        @Override boolean wayOut() { return out != null || mine != null && mine.wayOut(); }

        @Override public String toString() { return "cutting " + c.recipe().output() + " x" + c.times(); }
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
    private class SmeltAction extends StationAction {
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

        int settle;

        /** What is still in the furnace (fuel beyond a load of 64, a stopped smelt's input) back into the bag: the plan counts only what is
         *  carried and would get it again. With a full bag it stays. */
        void empty(Minecraft mc) {
            if (!loaded || mc.player == null || !(mc.player.containerMenu instanceof AbstractFurnaceMenu menu)) return;
            MenuWork.empty(new Leaving(new Clicks(mc, menu), new int[] {0, 0, 0}));
            if (borrowed.containsKey(pos)) borrowed.put(pos, menu.getSlot(1).getItem().copy());
            mc.player.closeContainer();
        }

        String work(Minecraft mc) {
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
                if (++settle < 4) return null;   // (the contents may arrive after the screen)
                String r = put(mc, menu, s.times(), s.fuelCount());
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

        /** The open furnace takes {@code items} and their fuel; a failure when it is another's or does not take them. */
        String put(Minecraft mc, AbstractFurnaceMenu menu, int items, int fuelCount) {
            LocalPlayer p = mc.player;
            // a furnace gathering did not put down and that holds something is another player's (or a village's):
            // take nothing out of it, and make one (findStation passes it by from now on). One it used before may
            // hold the fuel it left there and still burn; anything more was put there since
            if (!placedStations.contains(pos)) {
                ItemStack left = borrowed.get(pos), f = menu.getSlot(1).getItem();
                boolean free = menu.getSlot(0).getItem().isEmpty() && menu.getSlot(2).getItem().isEmpty()
                    && (left == null ? !menu.isLit() && f.isEmpty() : f.isEmpty() || ItemStack.isSameItem(f, left) && f.getCount() <= left.getCount());
                if (!free) {
                    p.closeContainer();
                    unreachable.add(pos);
                    return "the furnace at " + pos.toShortString() + " is in use: left alone (another one next time)";
                }
                borrowed.put(pos, ItemStack.EMPTY);
            }
            loaded = true;
            // anything else in its slots out first
            Clicks furnace = new Clicks(mc, menu);
            java.util.function.IntPredicate goesIn = i -> input.test(menu.slots.get(i).getItem()) && (s.uses().isEmpty() || s.uses().containsKey(furnace.id(i)));
            for (int i = 0; i < 3; i++) {
                ItemStack in = menu.getSlot(i).getItem();
                if (!in.isEmpty() && !(i == 0 && goesIn.test(0)) && !(i == 1 && in.is(fuel))) click(mc, menu, i, 0, ContainerInput.QUICK_MOVE);
            }
            return MenuWork.load(new Leaving(furnace, new int[] {0, 0, 0}), goesIn, i -> menu.slots.get(i).getItem().is(fuel), items, fuelCount);
        }

        @Override public String toString() { return "smelting " + s.times() + " " + s.recipe().output(); }
    }

    /** A smelt over several furnaces that was broken off while they were filled. */
    private BatchSmeltAction stillSmelting;

    /**
     * One smelt over several furnaces: each load into a furnace of its own, then round them for the output. A furnace that can't be had or
     * filled ends the loading; what is in is smelted and the next plan asks for the rest.
     */
    private final class BatchSmeltAction extends SmeltAction {
        /** The furnaces filled and not yet emptied, and the tick each is due. */
        final List<BlockPos> lit = new ArrayList<>();
        final List<Integer> due = new ArrayList<>();
        int next, filled, made;
        boolean collecting;

        BatchSmeltAction(Step.Smelt s) { super(s); }

        @Override BlockPos find(Minecraft mc) { return findStation(mc, station, STATION_R, lit); }

        @Override String work(Minecraft mc) {
            t++;
            if (input == null) return "unknown recipe " + s.recipe().id();
            if (collecting && sub.equals("wait")) {
                phase = "smelting " + s.recipe().output() + " " + made + "/" + filled + " (" + lit.size() + " furnaces)";
                if (t < due.get(0)) return null;
                pos = lit.get(0);
                sub = "walk";
                walkT = 0;
                phaseT = 0;
                return null;
            }
            if (!sub.equals("opened")) {
                if (collecting && !mc.level.getBlockState(pos).is(station)) return drop(mc, "the furnace at " + pos.toShortString() + " is gone");
                String r = open(mc);
                if (r == null || r.equals(OK)) return null;
                return collecting ? drop(mc, r) : enough(r);
            }
            LocalPlayer p = mc.player;
            if (!(p.containerMenu instanceof AbstractFurnaceMenu menu)) return collecting ? drop(mc, "the furnace closed") : enough("the furnace closed");
            if (++settle < 4) return null;   // (the contents may arrive after the screen)
            if (settle == 4) lastGain = t;
            if (!collecting) {
                Step.Smelt.Load load = s.loads().get(next);
                String r = put(mc, menu, load.items(), load.fuel());
                if (r != null) { empty(mc); close(mc); loaded = false; return enough(r); }
                lit.add(pos.immutable());
                due.add(t + load.items() * s.recipe().ticks());
                filled += load.items();
                loaded = false;   // (it stays in: it smelts while the others are filled)
                p.closeContainer();
                if (++next < s.loads().size()) { sub = "find"; settle = 0; } else collect();
                return null;
            }
            loaded = true;
            ItemStack out = menu.getSlot(2).getItem();
            if (!out.isEmpty()) {
                int before = count(p, output);
                click(mc, menu, 2, 0, ContainerInput.QUICK_MOVE);
                int took = count(p, output) - before;
                if (took > 0) { made += took; lastGain = t; }
                return null;
            }
            if (menu.getSlot(0).getItem().isEmpty()) {
                if (++emptyT <= 1 || !AnswerWait.furnaceEmpty(emptyT, Answers.LATE)) return null;
                empty(mc);   // (fuel left over)
                return drop(mc, null);
            }
            emptyT = 0;
            if (t - lastGain > 20 * 30) return drop(mc, menu.getSlot(1).getItem().isEmpty() && !menu.isLit() ? "the furnace ran out of fuel" : "the furnace stopped smelting");
            return null;
        }

        /** Broken off (mobs, lava, a pause) with furnaces filled: nobody else knows of them, the plan would get all of it again. The next round empties them first. */
        @Override void stop(Minecraft mc) {
            super.stop(mc);
            loaded = false;
            if (lit.isEmpty()) return;
            collect();
            emptyT = 0;
            lastGain = t;
            stillSmelting = this;
        }

        private void close(Minecraft mc) { if (mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer(); }

        /** No further furnace is to be had: with none filled that is the step's failure. */
        private String enough(String why) {
            if (lit.isEmpty()) return why;
            note("  " + why + ": smelting in " + lit.size() + " furnaces, the rest later");
            collect();
            return null;
        }

        private void collect() {
            collecting = true;
            sub = "wait";
            settle = 0;
        }

        /** Done with the first furnace ({@code why} null: emptied). The step fails only when nothing at all came out. */
        private String drop(Minecraft mc, String why) {
            close(mc);
            loaded = false;
            if (why != null) note("  " + why);
            lit.remove(0);
            due.remove(0);
            sub = "wait";
            settle = 0;
            emptyT = 0;
            lastGain = t;
            if (!lit.isEmpty()) return null;
            return made > 0 || why == null ? OK : why;
        }

        @Override public String toString() { return "smelting " + s.times() + " " + s.recipe().output() + " in " + s.loads().size() + " furnaces"; }
    }

    /** Empty buckets filled at the nearest water: the exact place from the server (FluidScan), then by foot and hand. */
    private final class FillAction extends Action {
        final Step.Fill f;
        final Item full;
        java.util.concurrent.CompletableFuture<List<FluidScan.Pool>> search;
        List<FluidScan.Pool> pools;
        int target, pool = -1, poolT, usedT, uses;

        FillAction(Step.Fill f) { this.f = f; this.full = GameFacts.item(f.item()); }

        @Override String tick(Minecraft mc) {
            LocalPlayer p = mc.player;
            if (t++ == 0) {
                GatherWalk.cancel();   // (the walk of the step before may still be on: a chest not reached in its time)
                target = count(p, full) + f.count();
                // (not the water the bot itself left at the lava pool: it was out of reach there, or it would not be fetching more)
                search = FluidScan.find(mc, false, p.blockPosition(), 1, 6, q -> storage != null && storage.hasBase && storage.inBase(q.getX(), q.getY(), q.getZ(), 2)
                    || lavaPool != null && lavaPool.stream().anyMatch(c -> Math.abs(c.x() - q.getX()) <= 9 && Math.abs(c.z() - q.getZ()) <= 9 && Math.abs(c.y() - q.getY()) <= 9));
            }
            if (count(p, full) >= target) { GatherWalk.cancel(); return OK; }
            if (pools == null) {
                if (!search.isDone()) return t > 20 * 90 ? "the search for water took too long" : null;
                try { pools = search.join(); } catch (RuntimeException e) { return "the search for water failed: " + e; }
                note("  water: " + (pools.isEmpty() ? "none within about " + FluidScan.RADIUS + " blocks" : pools.size() + " places, nearest " + pools.get(0)));
            }
            if (pool < 0 || poolT > 20 * (60 + pools.get(pool).dist()) || uses > 8) {
                if (pool >= 0) note("  no water got at " + pools.get(pool) + (uses > 8 ? ": the bucket stays empty" : ": not reached") + "; next place");
                if (++pool >= Math.min(4, pools.size())) return "no water to fill the bucket";
                poolT = usedT = uses = 0;
            }
            FluidScan.Pool w = pools.get(pool);
            poolT++;
            // any open source of it in reach and in sight
            if (p.blockPosition().distSqr(w.at()) < 40 * 40 && poolT - usedT > 10) for (BlockPos q : w.cells()) {
                if (!inReach(p, q)) continue;
                Vec3 top = new Vec3(q.getX() + 0.5, q.getY() + 0.85, q.getZ() + 0.5);
                if (!seesWater(mc, top, q)) continue;
                GatherWalk.cancel();
                if (!hold(mc, st -> st.is(Items.BUCKET))) return "no empty bucket";
                useAt(mc, top);
                usedT = poolT;
                uses++;
                return null;
            }
            if (poolT == 1 || !GatherBaritone.walking() && poolT % 40 == 0) GatherBaritone.walkNear(w.at(), poolT > 20 * 40 ? 1 : 2);
            return null;
        }

        @Override void stop(Minecraft mc) { GatherWalk.cancel(); }

        @Override public String toString() { return "filling " + f.count() + " " + f.item(); }
    }

    /** The pool obsidian was made on last, so that a round that ended for a refill goes on there. */
    private List<PortalPlan.Cell> lavaPool;
    /** Rounds in a row that ended for a refill there with no obsidian got. */
    private int refills;
    /** Pools given up (a cell of each). */
    private final List<BlockPos> badPools = new ArrayList<>();
    private int poolFlights;
    private final List<BlockPos> blamedLava = new ArrayList<>();

    /** Lava pool, water bucket, obsidian: finds a pool (FluidScan), walks there, then does what {@link ObsidianMaker} says. */
    private final class ObsidianAction extends Action {
        final Step.Obsidian o;
        java.util.concurrent.CompletableFuture<List<FluidScan.Pool>> search;
        List<PortalPlan.Cell> cells;
        BlockPos near;
        ObsidianMaker maker;
        ObsidianMaker.Op op;
        int target, start, walkT, walkLimit, opT, had, lava, ops, lastGain, nudge;
        boolean dangerAtStart;

        ObsidianAction(Step.Obsidian o) { this.o = o; }

        /** Where it stood when it came near the pool: back there when done. */
        BlockPos entry;
        String result;
        int leaveT;

        /** Near lava on purpose: the run's own flight from lava is off. */
        boolean atPool() { return entry != null; }
        @Override boolean breakOk() { return maker == null || result != null; }
        @Override boolean placeOk() { return breakOk(); }

        @Override void stop(Minecraft mc) {
            AimFree.digTarget = null;
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            GatherWalk.cancel();
            GatherBaritone.inventory(true);
        }

        /** The end of the step, away from the lava first (the next one would only flee from it). */
        private String done(Minecraft mc, String r) {
            stop(mc);
            if (entry == null) return r;
            result = r;
            return null;
        }

        private String leave(Minecraft mc) {
            phase = "away from the lava pool";
            if (mc.player.blockPosition().distSqr(entry) <= 9 || leaveT > 20 * 30) { GatherWalk.cancel(); return result; }
            if (leaveT++ % 60 == 0 && !GatherBaritone.walking()) GatherBaritone.walkNear(entry, 2);
            return null;
        }

        @Override String tick(Minecraft mc) {
            LocalPlayer p = mc.player;
            if (result != null) return leave(mc);
            int have = count(p, Items.OBSIDIAN);
            if (t++ == 0) { GatherWalk.cancel(); start = have; target = have + o.count(); }   // (the walk of the step before may still be on)
            if (cells == null) {
                String r = findPool(mc);
                return r == null || cells != null ? null : done(mc, r);
            }
            if (maker == null) return toPool(mc);
            return work(mc, have);
        }

        /** Picks the next pool: the last one while there is something left of it, else what the scan finds. */
        private String findPool(Minecraft mc) {
            if (lavaPool != null) { take(mc, lavaPool); note("  back to the lava pool at " + near.toShortString()); return null; }
            if (search == null) search = FluidScan.find(mc, true, mc.player.blockPosition(), Math.max(4, o.count() + 3), 4,
                q -> storage != null && storage.hasBase && storage.inBase(q.getX(), q.getY(), q.getZ(), 8) || badPools.stream().anyMatch(b -> b.distSqr(q) < 6 * 6));
            if (!search.isDone()) return t > 20 * 90 ? "the search for lava took too long" : null;
            List<FluidScan.Pool> pools;
            try { pools = search.join(); } catch (RuntimeException e) { return "the search for lava failed: " + e; }
            if (pools.isEmpty()) return "no lava pool within about " + FluidScan.RADIUS + " blocks";
            note("  lava: " + pools.size() + " pools, nearest " + pools.get(0));
            List<PortalPlan.Cell> l = new ArrayList<>();
            for (BlockPos q : pools.get(0).cells()) l.add(new PortalPlan.Cell(q.getX(), q.getY(), q.getZ()));
            take(mc, l);
            return null;
        }

        private void take(Minecraft mc, List<PortalPlan.Cell> l) {
            cells = lavaPool = l;
            near = new BlockPos(l.get(0).x(), l.get(0).y(), l.get(0).z());
            walkT = 0;
            walkLimit = 20 * (120 + 2 * (int) Math.sqrt(near.distSqr(mc.player.blockPosition())));
        }

        /** A flight from lava on the way to the pool: at the second it takes another pool. It went back the way it had come and met the same
         *  lava again, six times in 24 s, and the run stopped (seen in a build). Lava that has cost a pool already is not the
         *  next one's fault: the way to it may lead back past it. */
        void fledOnTheWay(BlockPos from) {
            if (cells == null || blamedLava.stream().anyMatch(b -> b.distSqr(from) <= 3 * 3) || ++poolFlights < 2) return;
            blamedLava.add(from);
            poolFlights = 0;
            badPools.add(near);
            lavaPool = null;
            refills = 0;
            note("  the lava pool at " + near.toShortString() + " given up: lava or fire on the way to it");
        }

        /** This pool is no good: the next plan looks for another. */
        private String bad(Minecraft mc, String why) {
            badPools.add(near);
            lavaPool = null;
            refills = 0;
            poolFlights = 0;
            boolean some = count(mc.player, Items.OBSIDIAN) > start;
            note("  the lava pool at " + near.toShortString() + " given up: " + why);
            if (badPools.size() >= 5) return done(mc, "no obsidian from five lava pools");
            return done(mc, some ? OK : "no obsidian from the lava pool at " + near.toShortString() + ": " + why);
        }

        private String toPool(Minecraft mc) {
            LocalPlayer p = mc.player;
            phase = "walking to a lava pool at " + near.toShortString();
            boolean close = Math.hypot(p.getX() - near.getX(), p.getZ() - near.getZ()) < 9 && Math.abs(p.getY() - near.getY()) < 6;
            // there may be rock between: Baritone digs its way to where to pour from, and only then the maker (who digs no way) takes over
            if (stand != null) {
                BlockPos s = new BlockPos(stand.x(), stand.y(), stand.z());
                if (p.blockPosition().distSqr(s) <= 2 && p.onGround()) { stand = null; begin(mc); return null; }
                if (standT++ == 0 || !GatherBaritone.walking() && standT % 40 == 0) GatherBaritone.stand(s, false);
                return standT > 20 * 90 ? bad(mc, "no way to its bank") : null;
            }
            if (close && p.onGround()) {
                if (entry == null) entry = p.blockPosition();
                GatherWalk.cancel();
                var site = ObsidianMaker.look(world(mc), cells);
                boolean begun = cells.stream().anyMatch(c -> NetherRun.kind(mc, c) == CellBuilder.Kind.OBSIDIAN);
                note("  pool: " + site.sources() + " lava cells, " + (site.usable() ? "stand at " + site.stand() : "not usable: " + site.why()) + (begun ? ", some of it obsidian already" : ""));
                // (some obsidian there is worth a try without a place to pour from, but never under a lava fall)
                if (!site.usable() && (!begun || site.why().contains("lava falls"))) return bad(mc, site.why());
                if (site.usable()) stand = site.stand();
                else begin(mc);
                return null;
            }
            if (walkT++ == 0 || !GatherBaritone.walking() && walkT % 40 == 0) GatherBaritone.walkNear(near, 6);
            return walkT > walkLimit ? bad(mc, "not reached") : null;
        }
        PortalPlan.Cell stand;
        int standT;

        private void begin(Minecraft mc) {
            GatherWalk.cancel();
            maker = new ObsidianMaker(cells);
            GatherBaritone.inventory(false);   // (else it swaps its pickaxe into the hand while the bucket is needed)
            had = start;
            lastGain = t;
            phase = "making obsidian at " + near.toShortString();
        }

        /** The maker's operations. */
        private String work(Minecraft mc, int have) {
            LocalPlayer p = mc.player;
            var w = world(mc);
            if (have > had) { had = have; lastGain = t; }
            if (t - lastGain > 20 * 240) return bad(mc, "nothing gained in 4 minutes");
            boolean danger = CellBuilder.danger(w, new PortalPlan.Cell(p.getBlockX(), Mth.floor(p.getY() + 0.01), p.getBlockZ()));
            if (op != null && danger && !dangerAtStart) { note("  lava or fire at the bot: " + op.what() + " dropped"); dropKeys(mc); op = null; }
            if (op == null) {
                if (!p.onGround() && !danger && !p.isInWater() && t % 40 != 0) return null;
                op = maker.next(w, p.getX(), p.getY(), p.getZ(), target - have, count(p, Items.WATER_BUCKET) > 0, true);
                dangerAtStart = danger;
                opT = nudge = 0;
                if (++ops > 4000) return bad(mc, "4000 operations");
                note("  " + op);
                switch (op.what()) {
                    case DONE -> { lavaPool = null; refills = 0; return done(mc, have > start ? OK : "nothing to do at the lava pool"); }
                    case STUCK -> { return bad(mc, op.why()); }
                    case REFILL -> {   // (the next plan fills the bucket, then comes back here)
                        refills = have > start ? 0 : refills + 1;
                        return refills >= 3 ? bad(mc, "the water was lost three times") : done(mc, OK);
                    }
                    default -> { }
                }
                lava = count(p, Items.LAVA_BUCKET);
            }
            opT++;
            String r = switch (op.what()) {
                case WALK -> walk(mc);
                case POUR -> bucket(mc, Items.WATER_BUCKET);
                case SCOOP -> bucket(mc, Items.BUCKET);
                case PLACE -> put(mc);
                case BREAK -> dig(mc);
                default -> opT >= op.ticks() ? "" : null;
            };
            if (r == null) return null;
            if (!r.isEmpty()) { note("    did not work: " + r); maker.failed(op); }
            op = null;
            if (count(p, Items.LAVA_BUCKET) > lava) return bad(mc, "the bucket took lava");
            return null;
        }

        private void dropKeys(Minecraft mc) {
            AimFree.digTarget = null;
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            GatherWalk.cancel();
        }

        // each: null while busy, "" when done, else what went wrong

        private String walk(Minecraft mc) {
            LocalPlayer p = mc.player;
            BlockPos to = new BlockPos(op.cell().x(), op.cell().y(), op.cell().z());
            if (CellBuilder.AWAY.equals(op.why())) {
                if (opT == 1) GatherWalk.cancel();
                if (NetherRun.straight(mc, to, 0.3)) { dropKeys(mc); return ""; }
                if (opT > 60) { dropKeys(mc); return "not away after 3 s"; }
                return null;
            }
            if (p.blockPosition().equals(to) && p.onGround()) {   // to the middle of it: from an edge lava or the wrong cell may be in the way
                if (nudge == 0) GatherWalk.cancel();
                if (NetherRun.straight(mc, to, 0.25) || ++nudge > 15) { dropKeys(mc); return ""; }
                return null;
            }
            if (nudge > 0) { dropKeys(mc); nudge = 0; opT = 1; }
            if (opT == 1) { GatherBaritone.stand(to, false); return null; }
            if (opT > 10 && !GatherBaritone.walking() && !GatherBaritone.pathing()) return "Baritone stopped at " + p.blockPosition().toShortString();
            if (opT > 300) { GatherWalk.cancel(); return "not there after 15 s"; }
            return null;
        }

        /** The bucket used by look; done when it is the other bucket. */
        private String bucket(Minecraft mc, Item from) {
            LocalPlayer p = mc.player;
            if (opT == 1) {
                had = Math.max(had, count(p, Items.OBSIDIAN));
                if (!hold(mc, s -> s.is(from))) return "no " + from + " in the inventory";
                lava = count(p, Items.LAVA_BUCKET);
                buckets = count(p, from);
                useAt(mc, new Vec3(op.ax(), op.ay(), op.az()));
                return null;
            }
            if (count(p, from) < buckets) return "";
            return opT > 12 ? "the bucket stayed as it was" : null;
        }
        int buckets;

        private String put(Minecraft mc) {
            var c = op.cell();
            var a = op.against();
            CellBuilder.Kind k = NetherRun.kind(mc, c);
            if (k == CellBuilder.Kind.WEAK || k == CellBuilder.Kind.STRONG) return "";
            if (opT == 1) return hold(mc, s -> s.is(Items.COBBLESTONE) || s.is(Items.COBBLED_DEEPSLATE)) || hold(mc, s -> s.is(Items.DIRT)) ? null : "no block to place";
            if (opT == 3) useOn(mc, new BlockPos(a.x(), a.y(), a.z()), Direction.getApproximateNearest(c.x() - a.x(), c.y() - a.y(), c.z() - a.z()));
            return opT > 12 ? "nothing was placed" : null;
        }

        private String dig(Minecraft mc) {
            BlockPos b = new BlockPos(op.cell().x(), op.cell().y(), op.cell().z());
            var st = mc.level.getBlockState(b);
            if (st.isAir() || !st.getFluidState().isEmpty()) { AimFree.digTarget = null; return ""; }
            if (opT == 1) { holdBestTool(mc, st); return null; }
            if (opT > 20 * 14) { AimFree.digTarget = null; return "not broken after 14 s"; }   // (obsidian: 9.4 s with a diamond pickaxe)
            lookAt(mc.player, Vec3.atCenterOf(b));
            AimFree.digTarget = b;
            return null;
        }

        private ObsidianMaker.View world(Minecraft mc) {
            return new ObsidianMaker.View() {
                @Override public CellBuilder.Kind at(int x, int y, int z) { return NetherRun.kind(mc, new PortalPlan.Cell(x, y, z)); }
                @Override public boolean source(int x, int y, int z) {
                    var f = mc.level.getFluidState(new BlockPos(x, y, z));
                    return f.isSource() && f.is(net.minecraft.tags.FluidTags.WATER);
                }
                @Override public List<PortalPlan.Cell> drops() {
                    List<PortalPlan.Cell> l = new ArrayList<>();
                    for (var e : mc.level.entitiesForRendering())
                        if (e instanceof net.minecraft.world.entity.item.ItemEntity i && i.getItem().is(Items.OBSIDIAN) && i.distanceToSqr(mc.player) < 24 * 24)
                            for (int n = 0; n < i.getItem().getCount(); n++) l.add(new PortalPlan.Cell(i.getBlockX(), i.getBlockY(), i.getBlockZ()));
                    return l;
                }
            };
        }

        @Override public String toString() { return "making " + o.count() + " obsidian"; }
    }

    /** What a bucket used towards a point would take: the source at q (the bucket looks for sources only, past running water). */
    static boolean seesWater(Minecraft mc, Vec3 to, BlockPos q) {
        Vec3 eye = mc.player.getEyePosition();
        Vec3 end = eye.add(to.subtract(eye).normalize().scale(mc.player.blockInteractionRange()));
        var hit = mc.level.clip(new net.minecraft.world.level.ClipContext(eye, end, net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.SOURCE_ONLY, mc.player));
        return hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK && hit.getBlockPos().equals(q);
    }

    /** Uses what is in the hand while looking at a point (a bucket goes by where the player looks, not by a block named to the server). */
    static void useAt(Minecraft mc, Vec3 to) {
        lookAt(mc.player, to);
        if (mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND).consumesAction()) mc.player.swing(InteractionHand.MAIN_HAND);
    }

    /** Back to where the run started, then the build. */
    private final class GoHome extends Action {
        int limit = 20 * 180, lastGain, lastRepath;
        boolean placeEarly, climbAll;
        int settle, settleWait, gateWait;
        boolean homeRead, climbBlocks;
        Map<String, Integer> placedBefore = Map.of(), carriedBefore = Map.of();
        double best;
        BlockPos toward;
        @Override String tick(Minecraft mc) {
            LocalPlayer p = mc.player;
            // (the cell Baritone counts the feet in: on soul sand or mud, 1/8 below the cell's floor, blockPosition() is the
            // ground's own cell, and the bot was never home, "feet below the box floor", where Baritone had arrived)
            BlockPos bp = BlockPos.containing(p.getX(), p.getY() + 0.1251, p.getZ());
            if (t == 0) { homeChecked = false; raise = false; }
            if (t == 0 && digHome) {
                placeEarly = climbAll = true;
                List<String> any = scaffold.climb(THROW, carried(p));   // (held until the next round)
                if (!any.isEmpty()) try { GatherBaritone.throwaway(blockItems(any)); } catch (RuntimeException | LinkageError e) { /* nothing */ }
            }
            // home as the world stands now (the run dug and chopped round the site meanwhile), read once
            // the bot is within 24 blocks of the site: from further off the site's chunks may not be loaded yet, and an
            // unloaded column reads as air (a "pillar of 64")
            // (from the box's nearest side, not its corner: of a box over 22 wide the far side was never within 24)
            if (!homeRead && nearBox(bp)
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
                        if (pillarSlack == 0) pillarSlack = WalkHome.pillarSlack(pillarHeight(mc.level, r), bp.getY(), r.getY());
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
                carriedBefore = carried(p);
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
                    Set<String> kinds = WalkHome.climbKinds(mcbc.GatherBridge.tempKinds(schem, grassText != null), THROW.toArray(new String[0]));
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
                Set<String> through = new HashSet<>(letThrough);
                through.removeIf(k -> !closedHolds(again, k));   // (the way home may have used some of it up)
                if (!again.done() && (through.isEmpty() || !through.containsAll(again.missing().keySet()))) {
                    // after going up to a raised home, the blocks of its own pillar are not gathered
                    // again: the nearest dirt is the pillar itself, and the bot went down and up for ever
                    if (mcb.gather.Arrival.withinSlack(walkSlack, again, through)) note("short " + again.steps() + " of the goal, all of it extra for the way home: building");
                    else {
                        // the way home took these blocks: gather as many more on top, or the next way home takes them again, for ever
                        Map<String, Integer> took = OwnWalk.placedKinds();
                        for (var e : placedBefore.entrySet()) took.merge(e.getKey(), -e.getValue(), Integer::sum);
                        took = mcb.gather.Arrival.used(took, carriedBefore, carried(mc.player));
                        for (var e : mcb.gather.Arrival.raise(walkSlack, again, took).entrySet()) {
                            goal.merge(e.getKey(), e.getValue(), Integer::sum);
                            note("  the way home took " + took.get(e.getKey().replace("minecraft:", "")) + " " + e.getKey() + ": " + e.getValue() + " more on top");
                        }
                        // a pillar home that keeps coming back short is given up after 2 rounds (the old home then:
                        // a failure that ends, not a loop)
                        if (raise && ++raiseShort >= 2) { noRaise = true; raise = false; home = lowHome; note("  home: the pillar came back short twice; not pillaring again"); }
                        else if (noRaise && ++raiseShort >= 4) return "comes up to the build site short every time (the way up takes the blocks): " + again.steps();
                        note("short again at the build site: gathering more");
                        if (recover != null) recover.homeShort();
                        return OK;
                    }
                }
                String farm = farmProblem(schem, origin);   // (the builder works without the guard)
                if (farm != null) return "gathered everything, but the build did not start: " + farm;
                listPlaced(mc);
                buildGuard = BaseGuard.active();
                BaseGuard.clear();
                if (saved != null) { saved.restore(); saved = null; }
                if (restocking) {
                    endRestock();
                    GatherBridge.resumeBuild();
                    state = State.BUILDING;
                    phase = "building";
                    note("back at the build with the missing blocks; the build goes on");
                    return BUILD;
                }
                if (backToBuild > 0) BaseGuard.standing(null);   // (the box was kept while it walked back)
                String r = GatherBridge.startBuild(mc, name, schem, origin, personal, tempLeast, gaps);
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
    /** Furnaces of others that stood empty when this run used them, each with the fuel it left there. */
    private final Map<BlockPos, ItemStack> borrowed = new HashMap<>();
    private static java.lang.ref.WeakReference<Object> stationWorld = new java.lang.ref.WeakReference<>(null);

    BlockPos findStation(Minecraft mc, Block b, int r) { return findStation(mc, b, r, Set.of()); }

    /** The same, passing by those in {@code skip}. */
    BlockPos findStation(Minecraft mc, Block b, int r, java.util.Collection<BlockPos> skip) {
        if (stationWorld.get() != mc.level) { stationWorld = new java.lang.ref.WeakReference<>(mc.level); placedStations.clear(); }
        BlockPos p = mc.player.blockPosition();
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-r, -8, -r), p.offset(r, 8, r))) {
            if (!mc.level.getBlockState(q).is(b) || unreachable.contains(q) || skip.contains(q)) continue;
            if (b == Blocks.PUMPKIN && !placedStations.contains(q)) continue;   // (one that grew there is gathered, not cut)
            if (b != Blocks.CRAFTING_TABLE && (storage != null && storage.inBase(q.getX(), q.getZ(), 0) || chestNear(q) || BaseGuard.farmNear(q, 0) != null) && !placedStations.contains(q)) continue;
            double d = q.distSqr(p);
            if (d < bd) { bd = d; best = q.immutable(); }
        }
        return best;
    }

    /**
     * A free cell next to the player, on solid ground, out of the player's way and out of the build box; in the base
     * only beside the build box. {@code lone}: no chest beside it (so a chest put there stays a single chest).
     */
    BlockPos placeSpot(Minecraft mc, boolean lone) { return placeSpot(mc, lone, c -> true); }

    BlockPos placeSpot(Minecraft mc, boolean lone, java.util.function.Predicate<BlockPos> ok) {
        LocalPlayer p = mc.player;
        BlockPos feet = p.blockPosition();
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        // (up to 2 above the feet: from the bottom of a 2-deep pit, e.g. where a log was dug out, the rim is in reach)
        for (int dy = -1; dy <= 2; dy++) for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            BlockPos c = feet.offset(dx, dy, dz);
            if (Math.abs(dx) <= 0 && Math.abs(dz) <= 0) continue;
            if (p.getBoundingBox().inflate(0.05).intersects(new net.minecraft.world.phys.AABB(c))) continue;
            if (!siteCell(mc, c, lone)) continue;
            Vec3 hit = Vec3.atCenterOf(c.below()).add(0, 0.5, 0);
            double d = p.getEyePosition().distanceTo(hit);
            if (d > 4.2) continue;
            if (d < bd && ok.test(c)) { bd = d; best = c; }
        }
        return best;
    }

    /** What a cell for a station has to be, wherever the player stands. */
    private boolean siteCell(Minecraft mc, BlockPos c, boolean lone) {
        BlockState s = mc.level.getBlockState(c);
        // (not only literal air: short grass, flowers, a snow layer, leaf litter ... the station goes in their place;
        // water too: a block put there replaces it; one start is a swamp with water all round)
        if (!(s.isAir() || replaceable(s) || s.getBlock() == net.minecraft.world.level.block.Blocks.WATER) || badSpots.contains(c)) return false;
        BlockPos below = c.below();
        if (!standOn(mc, below)) return false;
        if (GatherBridge.inBox(schem, origin, c, 1) || BaseGuard.farmNear(c, 0) != null) return false;
        // the site's chest: at a height where the builder takes it as a supply container (Job's layout check)
        if (lone && (c.getY() < origin.getY() - 1 || c.getY() > origin.getY() + schem.sy + 4)) return false;
        // in the base: only right by the build box and under the open sky (never in a house)
        if ((storage != null && storage.inBase(c.getX(), c.getZ(), 0) || chestNear(c)) && !(GatherBridge.inBox(schem, origin, c, 3) && mc.level.canSeeSky(c))) return false;
        if (lone) for (Direction dir : Direction.Plane.HORIZONTAL) if (mc.level.getBlockState(c.relative(dir)).getBlock() instanceof ChestBlock) return false;
        return true;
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
        if (GatherBridge.inBox(schem, origin, f, 1) || BaseGuard.farmNear(f, 0) != null) return null;
        if (storage != null && storage.inBase(f.getX(), f.getZ(), 0) || chestNear(f)) return null;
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
            if (badSpots.contains(c) || GatherBridge.inBox(schem, origin, c, 1) || BaseGuard.farmNear(c, 0) != null) continue;
            if (storage != null && storage.inBase(c.getX(), c.getZ(), 0) || chestNear(c)) continue;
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

    /** The carried item that breaks the block fastest into the main hand; when none beats the bare hand, a tool in it is put away. */
    static void holdBestTool(Minecraft mc, BlockState s) {
        Inventory inv = mc.player.getInventory();
        float best = 1.0f;
        for (int i = 0; i < 36; i++) if (!spoils(inv.getItem(i)) && !SilkTool.spoils(inv, inv.getItem(i), s)) best = Math.max(best, inv.getItem(i).getDestroySpeed(s));
        if (best <= 1.0f) {
            // no tool is quicker: one in the hand would only lose a use (own mining dug more than half its dirt with the pickaxe it had for the stone)
            if (!inv.getSelectedItem().isDamageableItem()) return;
            for (int i = 0; i < 9; i++) if (!inv.getItem(i).isDamageableItem()) { inv.setSelectedSlot(i); return; }
            return;
        }
        final float b = best;
        hold(mc, st -> st.getDestroySpeed(s) >= b && !spoils(st) && !SilkTool.spoils(inv, st, s));
    }

    /** Whether the gather step under way would lose its drop with this item in hand ({@link Sources#spoils}). */
    private static boolean spoils(ItemStack st) {
        return current != null && current.action instanceof GatherAction ga && !st.isEmpty() && Sources.spoils(ga.g.source(), GameFacts.id(st.getItem()));
    }

    /** Off the hotbar, which the miner picks its tool from: what breaks the step's blocks and loses the drop. */
    static void stashSpoilers(Minecraft mc, mcb.gather.Source src) {
        LocalPlayer p = mc.player;
        Inventory inv = p.getInventory();
        if (p.containerMenu != p.inventoryMenu) return;
        for (int i = 0; i < 9; i++) {
            if (inv.getItem(i).isEmpty() || !Sources.spoils(src, GameFacts.id(inv.getItem(i).getItem()))) continue;
            int to = -1;
            for (int j = 9; j < 36 && to < 0; j++) if (inv.getItem(j).isEmpty()) to = j;
            for (int j = 9; j < 36 && to < 0; j++) if (!Sources.spoils(src, GameFacts.id(inv.getItem(j).getItem()))) to = j;
            if (to >= 0) mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, to, i, ContainerInput.SWAP, p);
        }
    }

    /** Shears into one of the first eight hotbar slots (an empty one, else the seventh). */
    static void shearsToHotbar(Minecraft mc) {
        LocalPlayer p = mc.player;
        Inventory inv = p.getInventory();
        for (int i = 0; i < 8; i++) if (inv.getItem(i).is(Items.SHEARS)) return;
        if (p.containerMenu != p.inventoryMenu) return;
        int to = 6;
        for (int i = 7; i > 0; i--) if (inv.getItem(i).isEmpty()) to = i;
        for (int i = 8; i < 36; i++) {
            if (!inv.getItem(i).is(Items.SHEARS)) continue;
            // (menu slots: the main inventory is 9..35, the hotbar 36..44)
            mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, i < 9 ? 36 + i : i, to, ContainerInput.SWAP, p);
            return;
        }
        // (the spare in the off hand, menu slot 45: carriesAny counts it, but nothing is broken with it there)
        if (p.getOffhandItem().is(Items.SHEARS)) mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, 45, to, ContainerInput.SWAP, p);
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

    /** The {@code tools} on the hotbar go into the pack, where Baritone does not take them from (webs: a sword and shears are as fast, and each brings something else). */
    static void offHotbar(Minecraft mc, List<String> tools) {
        if (tools.isEmpty()) return;
        LocalPlayer p = mc.player;
        Inventory inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            if (!tools.contains(GameFacts.id(inv.getItem(i).getItem()))) continue;
            if (p.containerMenu != p.inventoryMenu) return;
            int to = -1;
            for (int j = 9; j < 36 && to < 0; j++) if (inv.getItem(j).isEmpty()) to = j;
            for (int j = 9; j < 36 && to < 0; j++) if (!tools.contains(GameFacts.id(inv.getItem(j).getItem()))) to = j;
            if (to < 0) return;
            mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, to, i, ContainerInput.SWAP, p);
        }
    }

    /** The tool a dig is planned with onto the hotbar when it is not there, into slot 7 (Baritone puts its blocks in 8 and a pickaxe in 0). */
    static void keepOnHotbar(Minecraft mc, String tool) {
        LocalPlayer p = mc.player;
        List<String> slots = new ArrayList<>();
        for (int i = 0; i < 36; i++) slots.add(GameFacts.id(p.getInventory().getItem(i).getItem()));
        int i = DigSpeeds.offHotbar(slots, tool);
        if (i >= 0 && p.containerMenu == p.inventoryMenu) mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, i, 7, ContainerInput.SWAP, p);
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
