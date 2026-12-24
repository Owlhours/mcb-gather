package mcbc.gather;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import mcb.gather.Plan;
import mcb.gather.Step;
import mcb.gather.recover.Failure;
import mcb.gather.recover.Progress;
import mcb.gather.recover.Recovery;
import mcb.gather.recover.SmallSteps;
import mcb.gather.recover.Standstill;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * A gather run's side of the recovery rules (mcb.gather.recover): what they ask of the game and what they are told of the run.
 * -Dmcbc.recover=off (default): none of it, three equal failures or one failed walk home end the run. =report: that too, and the log says when the
 * run seems stuck or slow. =on: after a failed step the run takes the next way on ({@link Recovery.Rung}), and says so in the log.
 * A death still ends the run here: who counts deaths is the job's business.
 */
final class Recover {
    private static final String MODE = System.getProperty("mcbc.recover", "off");

    /** Null when switched off (or without the recipes, as in a survey). */
    static Recover of(GatherRun run) { return of(run, MODE); }

    static Recover of(GatherRun run, String mode) {
        if (!mode.equals("on") && !mode.equals("report") || run.facts == null || run.facts.list == null) return null;
        return new Recover(run, mode.equals("on"));
    }

    private final GatherRun run;
    /** Null when it only reports. */
    private Recovery rules;
    private final Progress progress = new Progress();
    private final SmallSteps small = new SmallSteps();
    private final Standstill still = new Standstill();
    /** The run's own time, in ms: ticks it was at work, so that neither a pause nor a slow game counts. */
    private long clock;
    private Map<String, Integer> goal, seenHave, before = Map.of();
    private double left;
    /** The failure the way on being tried is for, and the step it happened in. */
    private Failure failure;
    private Step failedStep;
    private Step step;

    private Recover(GatherRun run, boolean on) {
        this.run = run;
        this.rules = on ? fresh() : null;
    }

    /** From the top: nothing tried, nothing given up. */
    void forget() {
        if (rules != null) rules = fresh();
        failure = null;
    }

    private Recovery fresh() { return new Recovery(run.facts.list, run.facts.planner.sources(), run.facts.fuel); }

    Step step() { return step; }

    /** The kind of failure the way on is for. */
    Failure.Kind kind() { return failure == null ? Failure.Kind.UNKNOWN : failure.kind(); }

    /** What the player can do about the failure the way on is for. */
    String advice() { return failure == null ? "" : failure.advice(); }

    /** Whether it also decides what to do, not only reports. */
    boolean on() { return rules != null; }

    /** The plans one question to the rules asks for (up to a hundred): the world round the player is read once. */
    private Recovery.Plans plans(Minecraft mc) {
        List<Set<String>> read = new ArrayList<>();
        return (planner, notStored) -> {
            if (read.isEmpty()) { read.add(run.stationsNear(mc)); read.add(run.seen(mc)); }
            return run.plan(mc, planner, notStored, read.get(0), read.get(1));
        };
    }

    /** The start of a round. */
    Recovery.Move next(Minecraft mc) { return rules.next(plans(mc), clock); }

    /** A round's plan is known: the reports that go by rounds. */
    void round(Minecraft mc, Plan plan) {
        if (plan.done()) return;
        look(mc);
        if (progress.round(left)) run.note("  stuck? the work left has not got less for " + progress.since() + " rounds");
        String item = small.round(plan);
        if (item != null) run.note("  slow: " + item + " comes in small steps, and much more of it is needed later");
    }

    /** {@code s} begins (null: a walk, or a chest for the site). */
    void begin(Minecraft mc, Step s) {
        step = s;
        over = -1; from = null;
        before = GatherRun.carried(mc.player);
    }

    /** Every tick of an action: true when the way on being tried has had its time ({@link #again} then). */
    boolean tick(Minecraft mc) {
        clock += 50;
        if (clock % 10_000 == 0) {
            look(mc);
            if (still.seen(left, clock)) run.note("  stuck? nothing that counts has come in for " + Standstill.LONG / 60_000 + " minutes");
        }
        if (rules == null || step == null || failure == null) return false;
        if (clock % 1000 == 0) grown(mc, false);
        return rules.overtime(clock) && !gettingOn(mc.player.blockPosition());
    }

    /** A long walk (to where the seed map has the block) is no standing about: it may go on, for as long again and no longer. */
    private boolean gettingOn(BlockPos p) {
        if (over < 0) over = clock;
        if (from == null || Math.hypot(p.getX() - from.getX(), p.getZ() - from.getZ()) > 48) { from = p.immutable(); fromAt = clock; }
        return clock - fromAt < 60_000 && clock - over < Recovery.Limits.DEFAULT.rungMs();
    }

    /** When the time was up first (-1: not yet); where it was when it had last got 48 blocks further, and when. */
    private long over = -1, fromAt;
    private BlockPos from;

    /** The step ended well. */
    void worked(Minecraft mc) {
        if (rules != null && step != null) grown(mc, true);
    }

    /** What came in since the step began. A gather whose tool broke ends well too, with little or nothing got. */
    private void grown(Minecraft mc, boolean over) {
        Map<String, Integer> have = GatherRun.carried(mc.player);
        Set<String> got = new TreeSet<>(Failure.items(step));
        got.removeIf(i -> have.getOrDefault(i, 0) <= before.getOrDefault(i, 0));
        if (got.isEmpty()) return;
        if (over) rules.worked(step, have, plans(mc));
        else rules.gained(got, have, plans(mc));
        failure = null;
    }

    /** {@code step} failed at {@code at}: the way on. */
    Recovery.Move failed(Minecraft mc, Failure f, BlockPos at) {
        failure = f;
        failedStep = step;
        return rules.failed(step, f, new Recovery.Place(at.getX(), at.getY(), at.getZ()), plans(mc), clock);
    }

    /** The way on has had its time: as if what it was for had failed once more. */
    Recovery.Move again(Minecraft mc, BlockPos at) {
        step = failedStep;
        return failed(mc, failure, at);
    }

    /** The work left now, with the stations at hand and everything in sight; planned again only when what is carried has changed. */
    private void look(Minecraft mc) {
        Map<String, Integer> have = GatherRun.carried(mc.player);
        Map<String, Integer> g = Map.copyOf(run.goal);
        if (!g.equals(goal)) { if (goal != null) progress.restart(); goal = g; seenHave = null; }
        if (have.equals(seenHave)) return;
        seenHave = have;
        left = Progress.left(run.ahead(mc));
    }
}
