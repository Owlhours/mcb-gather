package mcbc.gather;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import mcb.gather.CellBuilder;
import mcb.gather.CellBuilder.Do;
import mcb.gather.CellBuilder.Kind;
import mcb.gather.NetherLimits;
import mcb.gather.PortalPlan;
import mcb.gather.PortalPlan.Cell;
import mcb.gather.PortalPlan.Stage;
import mcb.gather.PortalPlan.Want;
import mcbc.McbcMod;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * To the Nether and back, with what is carried (what is missing of the kit a {@link GatherRun} gets first): builds a nether portal near the player and
 * lights it, goes through, and either comes straight back ({@link Mode#PORTAL}) or closes the Nether-side portal in
 * ({@link Mode#SECURE}): lava near it filled in, every side of the frame covered with blocks a ghast's fireball can't
 * break, a 1x2 tunnel with a bend as the way in, and a plug in its mouth. The bot ends outside the plug, or opens it again and
 * goes home ({@link Mode#RETURN}), or first gathers something out there ({@link Mode#GATHER}): that is a {@link GatherRun} with a
 * {@link NetherWatch}, which has the player to itself while the phase is "gathering" and hands it back however it ends.
 *
 * <p>What to break and place, and from where, is {@link CellBuilder}'s; this does it: Baritone walks (it digs or bridges
 * only when the builder says there is no plain way), blocks are broken and placed as {@link GatherRun} does.
 * Client thread only. Any movement key, or /mcbc stop, ends it.
 */
public final class NetherRun {
    /** There and straight back; there and the far side closed in; that, and home through its tunnel; that, with something gathered near the portal in between; a fight for blaze rods where the player stands. */
    public enum Mode { PORTAL, SECURE, RETURN, GATHER, BLAZES }

    public static NetherRun current, last;

    /** Blocks that will do for the shell, the cheapest first; what else is carried and blast-proof comes after. */
    private static final List<Block> CHEAP = List.of(Blocks.COBBLESTONE, Blocks.COBBLED_DEEPSLATE, Blocks.BLACKSTONE, Blocks.BASALT, Blocks.STONE,
        Blocks.ANDESITE, Blocks.DIORITE, Blocks.GRANITE, Blocks.TUFF, Blocks.DEEPSLATE);
    /** For cells any block will do in. */
    private static final List<Block> FILL = List.of(Blocks.NETHERRACK, Blocks.DIRT);
    private static final int SHELL_BLOCKS = 150;
    /** What a stone pickaxe is good for, and the most of them made for a trip. */
    private static final int STONE_USES = NetherLimits.uses(131, 131), STONE_MOST = 4;

    private final Mode mode;
    private final long startMs = System.currentTimeMillis();
    private long endMs;
    private boolean done, pass;
    private String phase = "kit", endText;
    private int phaseT, ops, phases;
    private final List<String> log = new ArrayList<>();
    private final Map<String, Object> ledger = new LinkedHashMap<>();
    private final Set<KeyMapping> heldAtStart = new java.util.HashSet<>();
    private GatherBaritone.Saved saved;

    /** The portal worked on: the new one, then the Nether's, then the one come back to. */
    private PortalPlan plan;
    private PortalPlan home;
    private CellBuilder builder;
    private CellBuilder.Op op;
    private int nudge, deadT, relit, relights, loadingT, clearT, tries, sure;
    private boolean dangerAtStart;
    private Item inHand;
    private int opT, hidden, placed, broken, stepSide, entries, lights;
    /** The portal column (1 or 2) it goes in and out by: in the Nether the one the tunnel leads to. */
    private int column = 1;
    private int tunnelColumn;
    /** The shell is done with: through the portal is the only thing left to do here. */
    private boolean homeward;

    /** {@link Mode#GATHER}: what for, and why it went home (null: with all of it). */
    private Map<String, Integer> wants;
    /** A build's trip: the portal is not put into this box, and this is told how the trip ended (why it came home, or null) if the build may go on. */
    private BlockPos keepFrom, keepTo;
    private java.util.function.Consumer<String> after;
    private boolean stopped;
    private String homeWhy;
    /** The gathering run while it has the player; its last one stays for the reports. */
    private GatherRun outside;
    private boolean out;
    private NetherWatch watch;
    private int walks, burnT;

    private NetherRun(Mode mode) { this.mode = mode; }

    /** (BLAZES) the fight, or null. */
    private BlazeRun blazes;

    // ------------------------------------------------------------------------------------------------ start and end

    /** Starts; null, or why it can't. */
    public static String start(Minecraft mc, Mode mode) { return start(mc, mode, Map.of(), 1, null, null, null); }

    /** Fights for blaze rods in a room that stands already, from the cell the player is in ({@link BlazeRun}). Null, or why it can't start. */
    public static String startBlazes(Minecraft mc, int rods) {
        if (current != null || GatherRun.current != null || FarmRun.active() || mcbc.GatherBridge.gathering() || !mcbc.McbcPort.jobState().equals("NONE") && !mcbc.McbcPort.jobState().equals("DONE"))
            return "something is already running; /mcbc stop first";
        if (mc.player == null || mc.level == null) return "not in a world";
        String lack = BlazeRun.lacks(mc);
        if (lack != null) return lack;
        NetherRun r = new NetherRun(Mode.BLAZES);
        current = r;
        BlockPos p = mc.player.blockPosition();
        mcbc.record.Recorder.gatherStart(mc, "nether-blazes", new int[] {p.getX(), p.getY(), p.getZ()}, new int[] {1, 1, 1}, Map.of());
        r.blazes = new BlazeRun(rods, r::note);
        for (KeyMapping k : r.controls(mc)) if (mcbc.Keys.isPressed(k)) r.heldAtStart.add(k);
        r.phase = "fighting blazes";
        r.say("fighting for " + rods + " blaze rods: any movement key or /mcbc stop ends it");
        return null;
    }

    /** To the Nether for {@code n} of {@code item} (carried in all) and home with them; null, or why it can't. */
    public static String gather(Minecraft mc, String item, int n) {
        String id = item.replace("minecraft:", ""), why = NetherLimits.refusal(id);
        return why != null ? why : start(mc, Mode.GATHER, new LinkedHashMap<>(Map.of(id, n)), 2, null, null, null);
    }

    /** A build's trip for all of {@code wants} (item -> carried in all); the portal stays out of the box. Null, or why it can't. */
    static String forBuild(Minecraft mc, Map<String, Integer> wants, BlockPos keepFrom, BlockPos keepTo, java.util.function.Consumer<String> after) {
        for (String item : wants.keySet()) { String why = NetherLimits.refusal(item); if (why != null) return why; }
        return start(mc, Mode.GATHER, wants, 2, keepFrom, keepTo, after);
    }

    /** {@code kits}: how often what is missing may be gathered first. */
    private static String start(Minecraft mc, Mode mode, Map<String, Integer> wants, int kits, BlockPos keepFrom, BlockPos keepTo, java.util.function.Consumer<String> after) {
        if (current != null || GatherRun.current != null || FarmRun.active() || mcbc.GatherBridge.gathering() || !mcbc.McbcPort.jobState().equals("NONE") && !mcbc.McbcPort.jobState().equals("DONE"))
            return "something is already running; /mcbc stop first";
        if (!mcbc.Baritones.present()) return "this needs Baritone";
        if (mc.player == null || mc.level == null) return "not in a world";
        if (mc.level.dimension() != Level.OVERWORLD) return "start it in the overworld";
        if (mode == Mode.GATHER) {
            if (mc.level.getDifficulty() != net.minecraft.world.Difficulty.PEACEFUL) return "gathering in the Nether is for peaceful worlds only so far (/difficulty peaceful)";
            if (have(mc.player, wants)) return "there are " + wants + " carried already";
            for (var e : wants.entrySet()) { String u = GatherRun.netherUnable(mc, e.getKey(), e.getValue()); if (u != null) return u; }
        }
        String lack = lacks(mc, mode, wants);
        if (lack != null && kits == 0) return "the kit is short: " + lack;
        if (lack != null) {   // gathered first; then it starts again from here, with the kit
            Map<String, Integer> goal = new LinkedHashMap<>();
            goal.put("obsidian", 10);
            goal.put("flint_and_steel", 1);
            goal.put("cobblestone", mode == Mode.PORTAL ? 24 : 224);
            goal.put("dirt", 32);   // pillars and fillings
            if (lack.equals(NO_PICKAXE)) goal.put("stone_pickaxe", 1);   // (short of obsidian there is one from getting it)
            int uses = mode != Mode.GATHER || GatherRun.count(mc.player, Items.OBSIDIAN) < 10 ? 0 : usesNeeded(wants) - pickaxeUses(mc.player);
            if (uses > 0) goal.put("stone_pickaxe", GatherRun.count(mc.player, Items.STONE_PICKAXE) + Math.min(STONE_MOST, (uses + STONE_USES - 1) / STONE_USES));
            return GatherRun.kit(mc, "nether-kit", goal, () -> {
                String why = start(mc, mode, wants, kits - 1, keepFrom, keepTo, after);
                if (why != null) McbcMod.event("nether: not started after the kit: " + why);
                return why;
            });
        }
        NetherRun r = new NetherRun(mode);
        r.wants = wants;
        r.keepFrom = keepFrom;
        r.keepTo = keepTo;
        r.after = after;
        current = r;
        BlockPos p = mc.player.blockPosition();
        mcbc.record.Recorder.gatherStart(mc, "nether-" + mode.name().toLowerCase(Locale.ROOT), new int[] {p.getX(), p.getY(), p.getZ()}, new int[] {1, 1, 1}, Map.of());
        List<Block> keep = List.of(Blocks.OBSIDIAN, Blocks.COBBLESTONE);   // (never dug by Baritone: the frame, the shell. Other stone it may have to dig its way through)
        r.saved = GatherBaritone.Saved.apply(keep);
        GatherBaritone.neverBreak(keep);
        GatherBaritone.inventory(false);   // (else it takes the block for the next cell out of the hand again; only on a blind walk)
        GatherBaritone.avoidPortals(true);
        List<Item> scaffold = new ArrayList<>();
        for (Block b : FILL) scaffold.add(b.asItem());
        GatherBaritone.throwaway(scaffold);
        for (KeyMapping k : r.controls(mc)) if (mcbc.Keys.isPressed(k)) r.heldAtStart.add(k);
        r.say("nether run (" + mode.name().toLowerCase(Locale.ROOT) + "): any movement key or /mcbc stop ends it");
        return null;
    }

    public static boolean running() { return current != null; }

    /** The run to show in place of a gathering run: the current one, or the last thing that ran. */
    static NetherRun shown() {
        if (current != null) return current;
        return GatherRun.current == null && last != null && (GatherRun.last == null || last.endMs >= GatherRun.last.endMs) ? last : null;
    }

    public void stop(Minecraft mc, String why) { stopped = true; end(mc, false, why); }

    private void end(Minecraft mc, boolean ok, String why) {
        GatherRun g = outside;
        if (out) { out = false; if (GatherRun.current == g) g.fail(mc, why); }   // (first: it gives back what it changed of Baritone's settings)
        AimFree.digTarget = null;
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        if (mode == Mode.GATHER) {
            BaseGuard.clear();
            try { GatherWalk.cancel(); GatherBaritone.careful(false); } catch (RuntimeException | LinkageError e) { /* nothing */ }
        }
        try { GatherBaritone.cancel(); } catch (RuntimeException | LinkageError e) { /* nothing */ }
        try { GatherBaritone.avoidPortals(false); } catch (RuntimeException | LinkageError e) { /* nothing */ }
        if (saved != null) { saved.restore(); saved = null; }
        if (blazes != null) blazes.letGo(mc);
        pass = ok;
        endMs = System.currentTimeMillis();
        endText = "nether run (" + mode.name().toLowerCase(Locale.ROOT) + ") " + (ok ? "done: " : "stopped: ") + why + String.format(Locale.ROOT,
            "; %d placed, %d broken, %d of these on hidden faces, %.0f s", placed, broken, hidden, (endMs - startMs) / 1000.0);
        note((ok ? "END " : "FAIL ") + endText);
        say(endText);
        done = true;
        last = this;
        current = null;
        // (a build waits for this trip: it goes on from the overworld, never when the player ended it or died)
        if (after != null && !stopped && mc.player != null && mc.level != null && !mc.player.isDeadOrDying() && mc.level.dimension() == Level.OVERWORLD) after.accept(ok ? null : homeWhy != null ? homeWhy : why);
    }

    private static boolean have(LocalPlayer p, Map<String, Integer> wants) {
        return wants.entrySet().stream().allMatch(e -> GatherRun.count(p, GameFacts.item(e.getKey())) >= e.getValue());
    }

    private static String counted(LocalPlayer p, Map<String, Integer> wants) {
        List<String> out = new ArrayList<>();
        wants.forEach((k, n) -> out.add(GatherRun.count(p, GameFacts.item(k)) + " of " + n + " " + k));
        return String.join(", ", out);
    }

    private static int usesNeeded(Map<String, Integer> wants) {
        int uses = 0;
        for (var e : wants.entrySet()) uses += NetherLimits.usesNeeded(e.getKey(), e.getValue());
        return uses;
    }

    /** What the death screen says killed the player, or null while there is none. */
    static String deathCause(Minecraft mc) {
        if (!(mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen d)) return null;
        try {
            var f = net.minecraft.client.gui.screens.DeathScreen.class.getDeclaredField("causeOfDeath");
            f.setAccessible(true);
            return f.get(d) instanceof Component c ? c.getString() : "no cause given";
        } catch (ReflectiveOperationException | RuntimeException e) { return "cause not readable"; }
    }

    private void note(String m) {
        String line = String.format(Locale.ROOT, "%5.0fs %s", (System.currentTimeMillis() - startMs) / 1000.0, m);
        log.add(line);
        McbcMod.event("nether: " + line);
    }

    private void say(String m) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal("[MCB] " + m));
        McbcMod.event(m);
    }

    private void to(String next) {
        phase = next;
        phaseT = 0;
        phases++;
        note("-- " + next);
    }

    // -------------------------------------------------------------------------------------------------------- the loop

    /** Every client tick (Driver.preTick). */
    public static void tick(Minecraft mc) {
        NetherRun r = current;
        if (r == null) return;
        try {
            r.step(mc);
        } catch (RuntimeException e) {
            McbcMod.LOG.error("[mcbc] nether", e);
            r.end(mc, false, "internal error: " + e);
        }
    }

    private void step(Minecraft mc) {
        LocalPlayer p = mc.player;
        // the loading screen: the client does not move the player yet, and the server drops what it sends
        if (p != null && mc.level != null && (!p.connection.hasClientLoaded() || mc.gui.screen() instanceof net.minecraft.client.gui.screens.LevelLoadingScreen)) {
            AimFree.digTarget = null;
            mc.options.keyUp.setDown(false);
            if (++loadingT > 2400) end(mc, false, "two minutes on the loading screen");
            return;
        }
        loadingT = 0;
        phaseT++;
        if (p == null || mc.level == null) { if (phaseT > 1200) end(mc, false, "left the world"); return; }
        if (p.isDeadOrDying()) {
            String cause = deathCause(mc);
            if (cause == null && ++deadT < 40) return;   // (the server names it a moment later)
            end(mc, false, "the player died (" + (cause == null ? "cause not told" : cause) + ")" + (blazes == null ? "" : " after " + blazes.summary()) + " while: " + phase + ", at " + p.blockPosition().toShortString() + " in " + mc.level.dimension().identifier());
            return;
        }
        for (KeyMapping k : controls(mc)) {
            boolean down = mcbc.Keys.isPressed(k);
            if (!down) heldAtStart.remove(k);
            else if (mc.gui.screen() != null) heldAtStart.add(k);
            else if (!heldAtStart.contains(k)) { stopped = true; end(mc, false, "you pressed " + k.getName().replace("key.", "")); return; }
        }
        if (System.currentTimeMillis() - startMs > 40 * 60_000L) { end(mc, false, "40 minutes, still at: " + phase); return; }
        if (blazes != null) {
            String r = blazes.tick(mc);
            if (r != null) end(mc, r.isEmpty(), (r.isEmpty() ? "" : r + "; ") + blazes.summary());
            return;
        }
        boolean nether = mc.level.dimension() == Level.NETHER;
        if (nether != (entries == 1) && !phase.equals("waiting in the portal")) { end(mc, false, "in " + mc.level.dimension().identifier() + " unasked while: " + phase); return; }
        switch (phase) {
            case "kit" -> {
                String lack = lacks(mc, mode, wants);
                if (lack != null) { end(mc, false, "the kit is short: " + lack); return; }
                to("site");
            }
            case "site" -> {
                if (phaseT < 20) return;
                plan = site(mc);
                if (plan == null) { end(mc, false, "no place for a portal within 12 blocks"); return; }
                note("portal at " + plan);
                builder = new CellBuilder(plan.frameStages(), Set.of(), Set.of(), null, plan.y0() + 1);
                to("building the frame");
            }
            case "building the frame" -> { if (build(mc)) to("to the portal to light it"); }
            case "to the portal to light it" -> { if (toFront(mc, -1)) to("lighting"); }
            case "lighting" -> {
                if (kind(mc, plan.w(1, 1, 0)) == Kind.PORTAL) { home = plan; ledger.put("overworld", plan.toString()); stepSide = -1; to("entering"); return; }
                if (phaseT % 30 == 5) {
                    if (++lights > 3) {
                        String f = frameText(mc);
                        if (relit++ > 0) { end(mc, false, "the portal does not light; frame " + f); return; }
                        note("it does not light; the frame once more: " + f);   // (something in it, or a block that was not taken by the server)
                        lights = 0;
                        op = null;
                        builder = new CellBuilder(plan.frameStages(), Set.of(), Set.of(), null, plan.y0() + 1);
                        to("building the frame");
                        return;
                    }
                    if (!GatherRun.hold(mc, s -> s.is(Items.FLINT_AND_STEEL) || s.is(Items.FIRE_CHARGE))) { end(mc, false, "no flint and steel"); return; }
                }
                if (phaseT % 30 == 8) GatherRun.useOn(mc, pos(plan.w(1, 0, 0)), Direction.UP);
            }
            case "entering" -> {
                Kind k = kind(mc, plan.w(column, 1, 0));
                if (k == Kind.UNKNOWN && phaseT < 600) return;   // (not loaded is not gone)
                if (k != Kind.PORTAL && relights++ == 0) { note("the portal went out: lit again"); mc.options.keyUp.setDown(false); to("relighting"); return; }
                if (k != Kind.PORTAL) { end(mc, false, "the portal went out"); return; }
                // a second clear of it first, hitbox and all: touching one keeps the last trip's cooldown going
                if (clearT < 20) {
                    if (touching(mc, p)) { if (++tries > 3) end(mc, false, "can't get clear of the portal"); else to("stepping out"); return; }
                    clearT++;
                    return;
                }
                if (inside(p)) { mc.options.keyUp.setDown(false); to("waiting in the portal"); return; }
                if (press(mc, center(plan.w(column, 1, 0)), 100)) end(mc, false, "could not step into the portal");
            }
            case "waiting in the portal" -> {
                if (nether == (entries == 0)) { entries++; to("arriving"); return; }
                if (!inside(p) && phaseT > 5) { clearT = 0; to("entering"); return; }
                if (phaseT > 1200) end(mc, false, "a minute in the portal and nothing happened");   // (the first trip: the server makes the chunks there)
            }
            case "arriving" -> arriving(mc, nether);
            case "clearing the way out", "securing" -> {
                if (!phase.equals("securing")) otherSide(p);
                if (!build(mc)) return;
                if (phase.equals("securing")) {
                    boolean lit = true;
                    for (Cell c : plan.portalCells()) lit &= kind(mc, c) == Kind.PORTAL;
                    if (lit && mode == Mode.RETURN) {
                        note("the Nether portal is closed in; home again");
                        openTunnel();
                        return;
                    }
                    if (lit && mode == Mode.GATHER) { goOut(mc); return; }
                    if (mode == Mode.GATHER) { homeWhy = "the portal went out while the shell was built"; note(homeWhy); openTunnel(); return; }   // (lit again from inside)
                    end(mc, lit, lit ? "the Nether portal at " + plan + " is closed in; " + op.why() : "the shell stands but the portal went out");
                } else to("stepping out");
            }
            case GATHERING -> {   // (the other run has the player: nothing here touches a key or Baritone)
                if (GatherRun.current != outside) { backHome(mc, homeWhy == null ? "the gathering run is gone" : homeWhy); return; }
                // (a screen only holds it up, as it does every other part of this run)
                if (outside.state() == GatherRun.State.PAUSED && outside.pauseReason.startsWith(OwnerKeys.SCREEN) && mc.gui.screen() == null) outside.resume(mc);
            }
            case "back to the tunnel" -> toTunnel(mc);
            case "opening the tunnel" -> { if (build(mc)) to("through the tunnel"); }
            case "through the tunnel" -> {
                BlockPos t = pos(plan.w(column, 1, stepSide));
                if (p.blockPosition().equals(t) && p.onGround()) {
                    GatherBaritone.cancel();
                    if (!straight(mc, t, 0.15) && ++nudge < 40) return;
                    letGo(mc);
                    clearT = tries = nudge = 0;
                    to("entering");
                    return;
                }
                if (phaseT % 200 == 1) { GatherBaritone.inventory(false); GatherBaritone.rules(false, false); GatherBaritone.stand(t, false); }
                if (phaseT > 800) end(mc, false, "no way through the tunnel to " + t.toShortString() + ", still at " + p.blockPosition().toShortString());
            }
            case "relighting" -> {   // (a ghast's fireball puts it out; the frame holds)
                if (kind(mc, plan.w(column, 1, 0)) == Kind.PORTAL) { clearT = 0; to("entering"); return; }
                if (phaseT > 100) { end(mc, false, "the portal went out and does not light again; frame " + frameText(mc)); return; }
                if (phaseT % 30 == 5 && !GatherRun.hold(mc, s -> s.is(Items.FLINT_AND_STEEL) || s.is(Items.FIRE_CHARGE))) { end(mc, false, "the portal went out, and no flint and steel"); return; }
                if (phaseT % 30 == 8) GatherRun.useOn(mc, pos(plan.w(column, 0, 0)), Direction.UP);
            }
            case "stepping out" -> {
                Cell out = plan.w(column, 1, stepSide);
                if (!inside(p) && !touching(mc, p) && dist(p, out) < 0.3) {
                    mc.options.keyUp.setDown(false);
                    clearT = 0;
                    if (mode == Mode.PORTAL || entries == 0 || homeward) to("entering");   // (too near the portal on the way home: only a step back)
                    else secure(mc);
                    return;
                }
                if (press(mc, center(out), 100)) end(mc, false, "could not step out of the portal");
            }
            default -> end(mc, false, "no such phase: " + phase);
        }
    }

    private static final String GATHERING = "gathering";

    /** The plug out again, from where it was put in; the walls stay. */
    private void openTunnel() {
        homeward = true;
        op = null;
        column = tunnelColumn;
        List<Cell> t = plan.tunnelCells(column, stepSide);
        Map<Cell, Want> m = new LinkedHashMap<>();
        m.put(t.get(3).add(0, 1, 0), Want.AIR);
        m.put(t.get(3), Want.AIR);
        builder = new CellBuilder(List.of(new Stage("opening the tunnel", m, Set.of(plan.landing(column, stepSide)))), Set.of(), Set.of(), null, plan.y0() + 1);
        to("opening the tunnel");
    }

    /** The shell stands, the plug is in: the gathering run takes over. */
    private void goOut(Minecraft mc) {
        op = null;
        GatherBaritone.cancel();
        GatherBaritone.careful(true);
        watch = new NetherWatch(plan, tunnelColumn, stepSide, wants.keySet().stream().map(GameFacts::item).toList());
        BaseGuard.set(watch.guard);
        note("the Nether portal is closed in; out for " + wants);
        to(GATHERING);
        out = true;
        String why = GatherRun.nether(mc, wants, watch, w -> backHome(mc, w));
        if (why != null) backHome(mc, why); else outside = GatherRun.current;
    }

    /** The gathering run is over (why, or null: it has everything) and has let go of the player: home with what there is. */
    private void backHome(Minecraft mc, String why) {
        if (!out) return;   // (this run ended it)
        homeWhy = why;
        if (mc.player == null || mc.player.isDeadOrDying()) return;   // (step says so; back in the world within its minute it comes here again)
        out = false;
        if (outside != null) phases += outside.rounds;
        note(counted(mc.player, wants) + (why == null ? "" : ": " + why) + "; home");
        BaseGuard.set(watch.guard);   // (it took it down)
        walks = burnT = 0;
        to("back to the tunnel");
    }

    /** To the cell in front of the plug: the own walker first, then Baritone, which digs and bridges where it must (never the shell). */
    private void toTunnel(Minecraft mc) {
        LocalPlayer p = mc.player;
        Cell l = plan.landing(tunnelColumn, stepSide);
        if (p.onGround() && p.blockPosition().equals(pos(l))) {   // (the very cell: from the one beside it, still in the rock, there may be no way to it)
            GatherWalk.cancel();
            BaseGuard.clear();
            openTunnel();
            return;
        }
        if (mc.gui.screen() != null) { GatherWalk.cancel(); return; }
        GatherWalk.tick(mc);
        if (phaseT > 20 * 300) { end(mc, false, "no way back to the tunnel at " + pos(l).toShortString() + ", still at " + p.blockPosition().toShortString()); return; }
        // (only when it is in it: beside lava it goes on, or it would never get past)
        if (burnT > 0) burnT--;
        else if (p.isInLava() || p.isOnFire()) {
            note("  in lava or on fire at " + p.blockPosition().toShortString());
            BlockPos hz = GatherRun.hazardNear(mc);
            GatherWalk.cancel();
            GatherWalk.runAwayFrom(hz == null ? p.blockPosition() : hz, 6);
            burnT = 100;
            return;
        }
        if (phaseT % 40 != 1 || OwnWalk.walking() || GatherBaritone.walking()) return;
        GatherWalk.cancel();
        if (OwnWalk.ON && walks++ % 3 < 2) { OwnWalk.walkTo(pos(l)); return; }
        GatherBaritone.inventory(true);
        GatherBaritone.rules(true, true);
        // (what it brings is not put down on the way, unless there is nothing else)
        if (wants.containsKey("netherrack") && GatherRun.count(p, Items.DIRT) > 0) GatherBaritone.throwaway(List.of(Items.DIRT));
        GatherBaritone.stand(pos(l), false);
    }

    private void arriving(Minecraft mc, boolean nether) {
        LocalPlayer p = mc.player;
        if (phaseT < 20) return;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)   // the chunks round the portal
            if (chunk(mc, p.blockPosition().offset(dx * 20, 0, dz * 20)) == null) { if (phaseT > 1200) end(mc, false, "a minute after arriving the chunks round the portal are not there"); return; }
        PortalPlan at = portalNear(mc, p.blockPosition());
        if (at == null) { if (phaseT > 400) end(mc, false, "arrived in " + mc.level.dimension().identifier() + ", but no portal near " + p.blockPosition().toShortString()); return; }
        plan = at;
        column = 1;
        if (!nether) {
            ledger.put("back at", at.toString());
            boolean same = home != null && at.portalCells().equals(home.portalCells());
            String where = same ? "" : " (to another portal: " + at + ")";
            if (mode == Mode.GATHER) {
                end(mc, have(p, wants), "home with " + counted(p, wants) + where + (homeWhy == null ? "" : "; it came back for: " + homeWhy));
                return;
            }
            end(mc, true, "through the portal and back" + where);
            return;
        }
        ledger.put("nether", at.toString());
        int ex = Math.floorDiv(home.x0(), 8), ez = Math.floorDiv(home.z0(), 8);
        int off = Math.max(Math.abs(at.x0() - ex), Math.abs(at.z0() - ez));
        note("arrived at " + at + ", " + off + " blocks from " + ex + " " + ez + (off > 16 ? ": linked to another portal" : ""));
        // the side with less to do; the way out made safe from inside the portal
        int best = Integer.MAX_VALUE;
        for (int side : new int[] {-1, 1}) {
            int c = cost(mc, exit(side));
            if (c < best) { best = c; stepSide = side; }
        }
        clearWay();
        to("clearing the way out");
    }

    private void clearWay() {
        builder = new CellBuilder(List.of(exit(stepSide)), plan.lavaNear(), Set.of(), null, plan.y0() + 1);
        op = null;
    }

    /** Lava can chase it out on the side not meant: then that side is the way out. */
    private void otherSide(LocalPlayer p) {
        double z = plan.alongX() ? p.getZ() - plan.z0() - 0.5 : p.getX() - plan.x0() - 0.5;
        int side = z < 0 ? -1 : 1;
        if (op != null || Math.abs(z) < 0.9 || side == stepSide) return;
        note("out on the other side");
        stepSide = side;
        clearWay();
    }

    private Stage exit(int side) {
        Map<Cell, Want> m = new LinkedHashMap<>();
        m.put(plan.w(1, 0, side), Want.SOLID);
        m.put(plan.w(1, 2, side), Want.AIR);
        m.put(plan.w(1, 1, side), Want.AIR);
        return new Stage("way out", m, Set.of());
    }

    private void secure(Minecraft mc) {
        int fort = 0, lava = 0;
        Cell o = plan.w(1, 2, 0);
        for (int dx = -16; dx <= 16; dx++) for (int dy = -8; dy <= 12; dy++) for (int dz = -16; dz <= 16; dz++) {
            Block b = mc.level.getBlockState(new BlockPos(o.x() + dx, o.y() + dy, o.z() + dz)).getBlock();
            if (b == Blocks.NETHER_BRICKS || b == Blocks.POLISHED_BLACKSTONE_BRICKS || b == Blocks.GILDED_BLACKSTONE) fort++;
        }
        if (mode == Mode.GATHER && (fort > 0 || NetherWatch.fortNear(mc, mc.player.blockPosition(), NetherLimits.FORT))) {
            homeWhy = "a fortress or bastion within " + NetherLimits.FORT + " blocks of the portal";
            note(homeWhy + ": straight back");
            to("entering");   // (it stands clear of the portal, in front of it)
            return;
        }
        if (fort > 8) { end(mc, false, "unsafe arrival: a fortress or bastion within 16 blocks (" + fort + " of its blocks)"); return; }
        for (Cell c : plan.lavaNear()) if (kind(mc, c) == Kind.LAVA) lava++;
        List<String> mobs = new ArrayList<>();
        for (var e : mc.level.entitiesForRendering()) if (e != mc.player && e instanceof net.minecraft.world.entity.LivingEntity && e.distanceTo(mc.player) < 32) mobs.add(e.getType().toShortString());
        note("round the portal: " + lava + " lava sources within 4, mobs within 32: " + mobs);
        int best = Integer.MAX_VALUE;
        List<Stage> stages = null;
        int side = 0;
        for (int s : new int[] {-1, 1}) for (int px = 1; px <= 2; px++) {
            List<Stage> st = plan.shellStages(px, s, true);
            int c = 0;
            for (Stage x : st) c += cost(mc, x);
            if (c < best) { best = c; stages = st; side = s; tunnelColumn = px; ledger.put("tunnel", plan.tunnelCells(px, s).toString()); }
        }
        note("shell: about " + best + " cells to change; tunnel " + ledger.get("tunnel"));
        stepSide = side;
        builder = new CellBuilder(stages, plan.lavaZone(stages), plan.lavaNear(), plan.stairs(side), plan.y0() + 1);
        to("securing");
    }

    // ------------------------------------------------------------------------------------------------- the operations

    /** Does the builder's operations, one after the other; true when it is done (the run may have ended on a failure). */
    private boolean build(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (mc.gui.screen() != null) { AimFree.digTarget = null; return false; }   // (a break begun under a screen never ends)
        CellBuilder.World w = (x, y, z) -> kind(mc, new Cell(x, y, z));
        boolean danger = CellBuilder.danger(w, new Cell(p.getBlockX(), Mth.floor(p.getY() + 0.01), p.getBlockZ()));
        if (op != null && danger && !dangerAtStart) {   // lava came while it was at something else: that has to wait
            note("  lava or fire at the bot: " + op.what() + " dropped");
            letGo(mc);
            if (op.what() == Do.WALK) builder.failed(op);   // (its way goes past the lava: else it would be sent the same way again)
            op = null;
        }
        if (op == null) {
            dangerAtStart = danger;
            GatherBaritone.inventory(false);
            if (!p.onGround() && !danger && phaseT % 40 != 0) return false;   // falling or bobbing: where it stands is not known
            op = builder.next(w, p.getX(), p.getY(), p.getZ());
            opT = nudge = 0;
            if (op.what() == Do.DONE && ++sure < 2) { op = new CellBuilder.Op(Do.WAIT, op.cell(), null, null, false, "looking again"); opT = -10; return false; }   // asked again after a second: the last blocks are only this client's word until the server has answered
            if (op.what() != Do.DONE) sure = 0;
            if (op.what() == Do.DONE) { sure = 0; note(op.why()); CellBuilder.Op d = op; op = null; if (phase.equals("securing")) op = d; return true; }
            if (op.what() == Do.STUCK) { end(mc, false, phase + ": no way to go on, " + op.why()); return false; }
            if (placed > 700) { end(mc, false, phase + ": 700 blocks placed and not done"); return false; }
            if (++ops > 4000) { end(mc, false, phase + ": 4000 operations and not done"); return false; }
            note(op.toString());
        }
        opT++;
        String r = switch (op.what()) { case WALK -> op.why().equals(CellBuilder.AWAY) ? away(mc) : walk(mc); case WAIT -> opT >= 10 ? "" : null; case BREAK -> dig(mc); default -> place(mc); };
        if (r == null) return false;
        if (!r.isEmpty()) { note("  did not work: " + r); builder.failed(op); }
        else if (op.what() != Do.WALK && op.what() != Do.WAIT) { if (op.what() == Do.PLACE) placed++; else broken++; if (op.blind()) hidden++; }
        op = null;
        return false;
    }

    /** Each returns null while busy, "" when done, else what went wrong. */
    private String walk(Minecraft mc) {
        LocalPlayer p = mc.player;
        BlockPos t = pos(op.cell());
        if (p.blockPosition().equals(t) && p.onGround()) {   // then to the middle of it: at the edge the body is still in the cell it came from (the plug's)
            if (nudge == 0) GatherBaritone.cancel();
            if (straight(mc, t, 0.12) || ++nudge > 20) { letGo(mc); nudge = 0; return ""; }
            return null;
        }
        if (nudge > 0) { letGo(mc); nudge = 0; opT = 1; }   // (slid out of it again)
        if (opT == 1) { GatherBaritone.inventory(op.blind()); GatherBaritone.rules(op.blind(), op.blind()); GatherBaritone.stand(t, op.blind()); return null; }
        if (opT > 10 && !GatherBaritone.walking() && !GatherBaritone.pathing()) return "Baritone stopped at " + p.blockPosition().toShortString();
        if (opT > (op.blind() ? 1200 : 300)) { GatherBaritone.cancel(); return "not there after " + opT / 20 + " s"; }
        return null;
    }

    /** Out of lava or fire: straight at the safe cell, jumping (Baritone would plan first, and not start in lava). */
    private String away(Minecraft mc) {
        LocalPlayer p = mc.player;
        BlockPos t = pos(op.cell());
        if (opT == 1) GatherBaritone.cancel();
        if (straight(mc, t, 0.3)) { letGo(mc); return ""; }
        if (opT > 60) { letGo(mc); return "not away after 3 s"; }
        return null;
    }

    /** By the keys straight to the middle of a cell next to it, jumping where it must; true once there (the keys are let go then). */
    static boolean straight(Minecraft mc, BlockPos t, double near) {
        LocalPlayer p = mc.player;
        boolean there = Math.hypot(p.getX() - t.getX() - 0.5, p.getZ() - t.getZ() - 0.5) < near && Math.abs(p.getY() - t.getY()) < 0.6;
        if (!there) GatherRun.lookAt(p, new Vec3(t.getX() + 0.5, p.getEyeY(), t.getZ() + 0.5));
        mc.options.keyUp.setDown(!there);
        mc.options.keyJump.setDown(!there && (p.isInLava() || p.horizontalCollision || t.getY() > p.getY() + 0.5));
        return there;
    }

    private void letGo(Minecraft mc) {
        AimFree.digTarget = null;
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        GatherBaritone.cancel();
    }

    private String dig(Minecraft mc) {
        Kind k = kind(mc, op.cell());
        BlockPos t = pos(op.cell());
        if (k == Kind.AIR || k == Kind.LAVA || k == Kind.FLOW || k == Kind.WATER) { AimFree.digTarget = null; return ""; }
        if (opT == 1) { GatherRun.holdBestTool(mc, mc.level.getBlockState(t)); return null; }
        if (opT > 160) { AimFree.digTarget = null; return "not broken after 8 s"; }
        GatherRun.lookAt(mc.player, Vec3.atCenterOf(t));
        AimFree.digTarget = t;
        return null;
    }

    private String place(Minecraft mc) {
        Kind k = kind(mc, op.cell());
        if (k.name().equals("OBSIDIAN") || op.want() != Want.OBSIDIAN && (k == Kind.STRONG || op.want() == Want.SOLID && k == Kind.WEAK)) return "";
        if (opT == 1) {
            if (!pick(mc, op.want())) return fatal(mc, "out of blocks for " + op.want());
            inHand = mc.player.getMainHandItem().getItem();
            return null;
        }
        if (opT == 3 && mc.player.getMainHandItem().getItem() != inHand) return "the block went out of the hand";
        if (opT == 3) {
            Cell c = op.cell(), a = op.against();
            GatherRun.useOn(mc, pos(a), Direction.getApproximateNearest(c.x() - a.x(), c.y() - a.y(), c.z() - a.z()));
        }
        return opT > 12 ? "nothing was placed" : null;
    }

    private String fatal(Minecraft mc, String why) { end(mc, false, phase + ": " + why); return null; }

    /** A block for the want into the hand. */
    private boolean pick(Minecraft mc, Want w) {
        if (w == Want.OBSIDIAN) return GatherRun.hold(mc, s -> s.is(Items.OBSIDIAN));
        if (w == Want.SOLID) for (Block b : FILL) if (GatherRun.count(mc.player, b.asItem()) > 0) return GatherRun.hold(mc, s -> s.is(b.asItem()));
        for (Block b : CHEAP) if (GatherRun.count(mc.player, b.asItem()) > 0) return GatherRun.hold(mc, s -> s.is(b.asItem()));
        return GatherRun.hold(mc, NetherRun::blastProof);
    }

    /** Any other plain full block a fireball does not break (not obsidian: that is for frames). */
    static boolean blastProof(ItemStack s) {
        return s.getItem() instanceof BlockItem i && !s.is(Items.OBSIDIAN) && !(i.getBlock() instanceof EntityBlock) && !(i.getBlock() instanceof FallingBlock)
            && i.getBlock().getExplosionResistance() > 4 && i.getBlock().defaultBlockState().isCollisionShapeFullBlock(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    private static final String NO_PICKAXE = "no pickaxe";

    /** What the carried pickaxes are still good for, all together ({@link NetherLimits#uses}). */
    static int pickaxeUses(LocalPlayer p) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (GameFacts.id(s.getItem()).endsWith("_pickaxe")) n += NetherLimits.uses(s.getMaxDamage() - s.getDamageValue(), s.getMaxDamage());
        }
        return n;
    }

    /** What of the kit is missing, or null. */
    private static String lacks(Minecraft mc, Mode mode, Map<String, Integer> wants) {
        LocalPlayer p = mc.player;
        int obs = GatherRun.count(p, Items.OBSIDIAN), cheap = 0, pick = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.getInventory().getItem(i);
            // (not what it is sent for, which NetherWatch does not count either, nor what would make the shell a fortress to it)
            if (blastProof(s) && (mode != Mode.GATHER || !wants.containsKey(GameFacts.id(s.getItem())) && !NetherWatch.FORT.contains(Block.byItem(s.getItem())))) cheap += s.getCount();
            if (GameFacts.id(s.getItem()).endsWith("_pickaxe")) pick++;
        }
        if (current != null) current.note("kit: " + obs + " obsidian, " + cheap + " blast-proof blocks, " + pick + " pickaxes");
        if (obs < 10) return obs + " of 10 obsidian";
        if (GatherRun.count(p, Items.FLINT_AND_STEEL) + GatherRun.count(p, Items.FIRE_CHARGE) == 0) return "no flint and steel";
        if (pick == 0) return NO_PICKAXE;
        if (mode == Mode.GATHER) {
            int uses = pickaxeUses(p), want = usesNeeded(wants);
            if (uses < Math.min(want, STONE_MOST * STONE_USES)) return "pickaxes for " + uses + " blocks, not " + want;
        }
        int need = mode == Mode.PORTAL ? 12 : mode == Mode.GATHER ? SHELL_BLOCKS + NetherLimits.BLOCKS + 2 : SHELL_BLOCKS;
        return cheap < need ? cheap + " of " + need + " cobblestone (or other blast-proof blocks)" : null;
    }

    // ------------------------------------------------------------------------------------------------------- the world

    private static Object chunk(Minecraft mc, BlockPos q) {
        return mc.level.getChunkSource().getChunk(q.getX() >> 4, q.getZ() >> 4, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
    }

    static Kind kind(Minecraft mc, Cell c) {
        BlockPos q = pos(c);
        BlockState s = mc.level.getBlockState(q);
        Block b = s.getBlock();
        if (b == Blocks.VOID_AIR || chunk(mc, q) == null) return Kind.UNKNOWN;   // (hasChunkAt is always true on a client)
        if (b == Blocks.NETHER_PORTAL) return Kind.PORTAL;
        var f = s.getFluidState();
        if (f.is(net.minecraft.tags.FluidTags.LAVA)) return f.isSource() ? Kind.LAVA : Kind.FLOW;
        if (!f.isEmpty()) return Kind.WATER;
        if (s.isAir()) return Kind.AIR;
        if (b instanceof BaseFireBlock) return Kind.FIRE;
        if (s.getCollisionShape(mc.level, q).isEmpty()) return s.canBeReplaced() ? Kind.PLANT : Kind.OTHER;
        // (magma burns the feet: not a floor, so it is replaced)
        if (!s.isCollisionShapeFullBlock(mc.level, q) || b == Blocks.MAGMA_BLOCK || s.hasBlockEntity() || b == Blocks.NOTE_BLOCK || s.getMenuProvider(mc.level, q) != null) return Kind.OTHER;   // (a use on those opens or plays them)
        if (b == Blocks.OBSIDIAN) return Kind.OBSIDIAN;
        if (s.getDestroySpeed(mc.level, q) < 0) return Kind.FIXED;
        return b.getExplosionResistance() > 4 ? Kind.STRONG : Kind.WEAK;
    }

    /** Cells of a stage not as wanted, lava and gaps in the floor counted more. */
    private static int cost(Minecraft mc, Stage s) {
        int n = 0;
        for (var e : s.wants().entrySet()) {
            Kind k = kind(mc, e.getKey());
            boolean ok = switch (e.getValue()) { case AIR -> k == Kind.AIR; case SOLID -> k == Kind.WEAK || k == Kind.STRONG || k == Kind.OBSIDIAN || k == Kind.FIXED;
                case BLAST -> k == Kind.STRONG || k == Kind.OBSIDIAN || k == Kind.FIXED; case OBSIDIAN -> k == Kind.OBSIDIAN; };
            if (!ok) n += k == Kind.LAVA || k == Kind.FLOW ? 6 : k == Kind.UNKNOWN ? 20 : 1;
        }
        return n;
    }

    /** The nearest easy place for a portal: solid ground, nothing wet, hot or not a plain block in the way. */
    private PortalPlan site(Minecraft mc) {
        BlockPos at = mc.player.blockPosition();
        PortalPlan best = null;
        double bc = 70;   // (blocks to dig, mostly: a mine tunnel, where getting the kit may end, takes about 50)
        for (int dy = -4; dy <= 3; dy++) for (int dx = -12; dx <= 12; dx++) for (int dz = -12; dz <= 12; dz++) for (boolean ax : new boolean[] {true, false}) {
            PortalPlan q = new PortalPlan(at.getX() + dx, at.getY() + dy, at.getZ() + dz, ax);
            // ground to stand on in front, before anything is dug or filled
            Kind g = kind(mc, q.w(1, 0, -1)), a = kind(mc, q.w(1, 1, -1));
            if (g != Kind.WEAK && g != Kind.STRONG || a != Kind.AIR && a != Kind.PLANT) continue;
            double c = Math.sqrt(dx * dx + dz * dz) * 0.3;
            if (c >= bc) continue;
            boolean bad = false;
            for (Stage s : q.frameStages()) for (Cell w : s.wants().keySet()) {
                Kind k = kind(mc, w);
                if (k == Kind.WATER || k == Kind.LAVA || k == Kind.FLOW || k == Kind.FIRE || k == Kind.UNKNOWN || k == Kind.FIXED || k == Kind.OTHER || k == Kind.PORTAL) { bad = true; break; }
                if (mc.player.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(pos(w))) && w.y() == q.y0()) { bad = true; break; }
            }
            if (bad || inKept(q)) continue;
            c += cost(mc, q.frameStages().get(0));
            if (c < bc) { bc = c; best = q; }
        }
        return best;
    }

    /** A portal there would stand in or against the box of the build that waits for this trip. */
    private boolean inKept(PortalPlan q) {
        if (keepFrom == null) return false;
        for (Cell w : q.frameBox()) if (w.x() >= keepFrom.getX() - 2 && w.x() <= keepTo.getX() + 2 && w.z() >= keepFrom.getZ() - 2 && w.z() <= keepTo.getZ() + 2
            && w.y() >= keepFrom.getY() - 2 && w.y() <= keepTo.getY() + 2) return true;
        return false;
    }

    /** The lit 2x3 portal nearest to a position, within 16. */
    private static PortalPlan portalNear(Minecraft mc, BlockPos at) {
        PortalPlan best = null;
        double bd = 1e9;
        for (BlockPos q : BlockPos.betweenClosed(at.offset(-16, -16, -16), at.offset(16, 16, 16))) {
            if (mc.level.getBlockState(q).getBlock() != Blocks.NETHER_PORTAL) continue;
            for (boolean ax : new boolean[] {true, false}) {
                PortalPlan t = ax ? new PortalPlan(q.getX() - 1, q.getY() - 1, q.getZ(), true) : new PortalPlan(q.getX(), q.getY() - 1, q.getZ() - 1, false);
                boolean all = true;
                for (Cell c : t.portalCells()) if (kind(mc, c) != Kind.PORTAL) { all = false; break; }
                if (!all || kind(mc, t.w(1, 0, 0)) != Kind.OBSIDIAN || kind(mc, t.w(0, 1, 0)) != Kind.OBSIDIAN) continue;
                double d = q.distSqr(at);
                if (d < bd) { bd = d; best = t; }
            }
        }
        return best;
    }

    private String frameText(Minecraft mc) {
        StringBuilder sb = new StringBuilder();
        for (Cell c : plan.frameBox()) sb.append(c).append('=').append(kind(mc, c)).append(", ");
        return sb.toString();
    }

    // ------------------------------------------------------------------------------------------------------ on its feet

    private boolean inside(LocalPlayer p) {
        return plan.portalCells().contains(new Cell(p.getBlockX(), p.getBlockY(), p.getBlockZ()));
    }

    /** Baritone to the cell in front of the portal; true once there. */
    private boolean toFront(Minecraft mc, int side) {
        BlockPos t = pos(plan.w(1, 1, side));
        if (mc.player.blockPosition().equals(t) && mc.player.onGround()) { GatherBaritone.cancel(); return true; }
        if (phaseT % 200 == 1) { GatherBaritone.rules(false, false); GatherBaritone.stand(t, false); }
        if (phaseT > 800) end(mc, false, "could not get in front of the portal at " + t.toShortString());
        return false;
    }

    /** Walks straight at a point with the forward key; true when it has not got there in {@code max} ticks. */
    private boolean press(Minecraft mc, Vec3 to, int max) {
        LocalPlayer p = mc.player;
        GatherRun.lookAt(p, new Vec3(to.x, p.getEyeY(), to.z));
        mc.options.keyUp.setDown(true);
        return phaseT > max + 20;
    }

    /** The hitbox touches a portal block (the game counts that as being in it, whatever cell the feet are in). */
    private static boolean touching(Minecraft mc, LocalPlayer p) {
        var b = p.getBoundingBox().inflate(0.03);
        for (BlockPos q : BlockPos.betweenClosed(BlockPos.containing(b.minX, b.minY, b.minZ), BlockPos.containing(b.maxX, b.maxY, b.maxZ)))
            if (mc.level.getBlockState(q).getBlock() == Blocks.NETHER_PORTAL) return true;
        return false;
    }

    private static double dist(LocalPlayer p, Cell c) { return Math.hypot(p.getX() - c.x() - 0.5, p.getZ() - c.z() - 0.5); }

    private static Vec3 center(Cell c) { return Vec3.atBottomCenterOf(pos(c)); }

    private static BlockPos pos(Cell c) { return new BlockPos(c.x(), c.y(), c.z()); }

    private KeyMapping[] controls(Minecraft mc) {
        var o = mc.options;
        return new KeyMapping[] {o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keyShift, o.keyAttack, o.keyUse};
    }

    // -------------------------------------------------------------------------------------------------- for the tests

    /** Steps for the harness's progress rules: it takes 200 rounds without a build for a loop. */
    private int rounds() { return phases + ops / 25 + (out && outside != null ? outside.rounds : 0) + (blazes == null ? 0 : blazes.progress()); }

    /** One state for both runs: this one's, and while the other has the player what that is at. */
    private boolean paused() { return out && outside != null && outside.state() == GatherRun.State.PAUSED; }

    private String shownState() { return done ? "DONE" : paused() ? "PAUSED" : "RUNNING"; }

    private String shownPhase() { return out && outside != null ? outside.phase + " in the Nether" : phase; }   // (its own words first: the harness sees what it gathers by "gathering 5 quartz")

    String recState() { return shownState() + "\t" + shownPhase() + "\t" + rounds(); }

    Map<String, Object> describe() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", "nether-" + mode.name().toLowerCase(Locale.ROOT));
        m.put("state", shownState());
        m.put("phase", shownPhase());
        if (paused()) m.put("pauseReason", outside.pauseReason);
        if (mode == Mode.GATHER) {
            LocalPlayer p = Minecraft.getInstance().player;
            m.put("item", String.join(", ", wants.keySet()));
            m.put("wanted", wants.values().stream().mapToInt(Integer::intValue).sum());
            m.put("carried", p == null ? 0 : wants.keySet().stream().mapToInt(k -> GatherRun.count(p, GameFacts.item(k))).sum());
            m.put("homeWhy", homeWhy);
            if (outside != null) m.put("gatherLog", new ArrayList<>(outside.log.subList(Math.max(0, outside.log.size() - 80), outside.log.size())));
        }
        // (with what it was at last: the results of a run far away hold only this text)
        m.put("endText", !done || pass ? endText : endText + "; last: " + String.join(" | ", log.subList(Math.max(0, log.size() - 14), log.size()).stream().map(l -> l.strip().replaceAll("\\s+", " ")).toList()));
        m.put("pass", pass);
        m.put("rounds", rounds());
        m.put("gatherMs", (done ? endMs : System.currentTimeMillis()) - startMs);
        m.put("totalMs", (done ? endMs : System.currentTimeMillis()) - startMs);
        m.put("ledger", new LinkedHashMap<>(ledger));
        m.put("placed", placed);
        m.put("broken", broken);
        m.put("hidden", hidden);
        m.put("log", new ArrayList<>(log.subList(Math.max(0, log.size() - 400), log.size())));   // (a copy: another thread writes it out)
        return m;
    }
}
