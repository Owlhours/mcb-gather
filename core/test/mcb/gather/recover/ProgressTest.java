package mcb.gather.recover;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import mcb.gather.Books;
import mcb.gather.Plan;
import mcb.gather.Recipe;
import mcb.gather.Sources;
import mcb.gather.Step;
import org.junit.jupiter.api.Test;

/** Rounds that all say "ok" and get nowhere are noticed; rounds that get somewhere, however slowly, are not. */
class ProgressTest {
    /** Whether {@link SmallSteps} said something in the last {@link #reported}. */
    static boolean slow;

    /** Rounds until it is reported, or 0 when the run got everything first ({@code after}: what happens to the inventory after each step). */
    static int reported(Books b, Map<String, Integer> goal, Consumer<Field> after, int max) {
        Field f = new Field(b, goal);
        Progress p = new Progress();
        SmallSteps small = new SmallSteps();
        slow = false;
        for (int round = 1; round <= max; round++) {
            Plan plan = f.plan(b.planner(), Set.of());
            if (plan.done()) return 0;
            slow |= small.round(plan) != null;
            if (p.round(Progress.left(b.planner(), goal, f.inv, Map.of()))) return round;
            f.run1(plan.first());
            after.accept(f);
        }
        return -1;
    }

    @Test void whatIsUsedUpAgainAndAgainIsNoticed() {
        Books b = Books.few();
        // 8 cobblestone gathered, and something else uses them up before the furnace is made
        int r = reported(b, Map.of("furnace", 1), f -> { if (f.has("cobblestone") >= 8) f.inv.put("cobblestone", 0); }, 60);
        assertTrue(r > Progress.ROUNDS && r <= 25, "reported in round " + r);
        // planks sawn and burnt, for ever
        r = reported(b, Map.of("oak_door", 3), f -> f.inv.put("oak_planks", 0), 60);
        assertTrue(r > Progress.ROUNDS && r <= 25, "reported in round " + r);
    }

    @Test void aLongDigIsNoLoop() {
        Books b = Books.few();
        // 600 cobblestone, 8 of them a round: the same step 75 times, and each gets nearer
        int r = reported(b, Map.of("cobblestone", 600), f -> { if (f.has("cobblestone") > 0 && f.last instanceof Step.Gather g && g.item().equals("cobblestone")) f.inv.merge("cobblestone", 8 - g.count(), Integer::sum); }, 400);
        assertEquals(0, r);
        assertFalse(slow, "one big need, all of it the first step");
    }

    /**
     * Runs that do get there are seldom reported. Not never: the planner's next plan can cost more than the rest of its last one with nothing
     * lost (a few planks more, another kind of wood), and when small crafts follow, ten rounds go by before that is made good.
     */
    @Test void ordinaryRunsAreSeldomReported() {
        assertTrue(share(Books.few(), 300) <= 0.02);
        Books g = Books.game();
        if (g != null) assertTrue(share(g, 200) <= 0.02);
    }

    /** The share of random runs that are reported though every step works; every twelfth step loses the stations near. */
    static double share(Books b, int runs) {
        List<String> can = b.can();
        int n = 0;
        for (int seed = 0; seed < runs; seed++) {
            Random r = new Random(seed);
            Map<String, Integer> goal = new LinkedHashMap<>();
            for (int i = 1 + r.nextInt(5); i > 0; i--) goal.put(can.get(r.nextInt(can.size())), 1 + r.nextInt(100));
            int at = reported(b, goal, f -> { if (r.nextInt(12) == 0) f.near.clear(); }, 2000);
            assertTrue(at >= 0, "no end: seed " + seed + " " + goal);
            if (at > 0) n++;
        }
        return n / (double) runs;
    }

    @Test void aHangWithinAStepIsNoticedByTheClock() {
        Standstill s = new Standstill();
        long min = 60_000;
        assertFalse(s.seen(37, 0));
        assertFalse(s.seen(37, 4 * min));
        assertFalse(s.seen(36, 4 * min), "a block more");
        assertFalse(s.seen(36, 8 * min));
        assertFalse(s.seen(40, 8 * min + 1), "something lost is not something got");
        assertTrue(s.seen(36, 9 * min));
        assertFalse(s.seen(36, 10 * min), "said once");
        assertTrue(s.seen(36, 14 * min));
        assertFalse(s.seen(0, 15 * min));
        assertFalse(s.seen(0, 60 * min), "all is there: the way home has its own limit");
    }

    @Test void aRecordingIsReadRoundByRound() {
        Books b = Books.few();
        StringBuilder t = new StringBuilder("H\t{\"format\":\"mcbrec\",\"goal\":{\"furnace\":1}}\nE\t0\tgather_start\tx\n");
        for (int i = 1; i <= 15; i++) t.append("E\t").append(i * 100).append("\tmcbc\t  5s round ").append(i).append(": gather 8 cobblestone\nI\t").append(i * 100 + 3)
            .append("\tminecraft:wooden_pickaxe:1 minecraft:cobblestone:").append(i < 4 ? i : 4).append('\n');
        ProgressReplay.Result r = ProgressReplay.replay(b, t.toString());
        assertEquals(15, r.rounds());
        assertEquals(14, r.first(), "4 cobblestone from round 4 on");
        assertEquals("gather 8 cobblestone", r.step());
        assertTrue(r.reports() == 1 && r.bare() == 14, r + "");
    }

    /**
     * The two "loops" of the big builds (fixed elsewhere), with those fixes' inputs. The same
     * small step comes back for dozens of rounds, but every round brings something the goal needs: slow, not stuck. {@link SmallSteps} says so,
     * {@link Progress} does not.
     */
    @Test void theSmallStepsOfTheBigBuildsDoGetNearer() {
        List<String> planks = List.of("oak_planks", "birch_planks");
        List<Recipe> r = new ArrayList<>(List.of(
            Recipe.craft("oak_planks", true, "oak_planks", 4, List.of(List.of("oak_log"))),
            Recipe.craft("stick", true, "stick", 4, List.of(planks, planks)),
            Recipe.craft("crafting_table", true, "crafting_table", 1, List.of(planks, planks, planks, planks)),
            Recipe.craft("wooden_pickaxe", false, "wooden_pickaxe", 1, List.of(planks, planks, planks, List.of("stick"), List.of("stick"))),
            Recipe.craft("furnace", false, "furnace", 1, java.util.Collections.nCopies(8, List.of("cobblestone", "cobbled_deepslate"))),
            Recipe.craft("stone_bricks", false, "stone_bricks", 4, java.util.Collections.nCopies(4, List.of("stone"))),
            Recipe.smelt("stone", "stone", List.of("cobblestone"), 200)));
        Books b = new Books(r, Sources.sources(Map.of("stone", List.of("wooden_pickaxe"), "deepslate", List.of("wooden_pickaxe"))), Map.of("oak_planks", 300, "oak_log", 300));

        Map<String, Integer> goal = new LinkedHashMap<>();
        goal.put("stone_bricks", 40);
        goal.put("cobblestone", 974);
        int[] n = same(b, goal, Map.of("cobblestone", 449, "oak_log", 28, "oak_planks", 204, "stick", 1, "wooden_pickaxe", 2, "crafting_table", 1), "gather 8 cobblestone/cobbled_deepslate");
        assertTrue(n[0] >= 50, "(control) " + n[0] + " rounds of the same step");
        assertEquals(0, n[1], "reported in round");
        assertTrue(n[2] >= 10 && n[2] <= 30, "small steps reported in round " + n[2]);

        goal.clear();
        goal.put("cobblestone", 100);
        goal.put("oak_planks", 1184);
        n = same(b, goal, Map.of("oak_log", 298, "oak_planks", 132), "craft oak_planks x3 (12)");
        assertTrue(n[0] >= 50, "(control) " + n[0] + " rounds of the same step");
        assertEquals(0, n[1], "reported in round");
        assertTrue(n[2] >= 10 && n[2] <= 30, "small steps reported in round " + n[2]);
    }

    /** {how often {@code step} came first in up to 200 rounds, the round it was first reported in or 0, the same for {@link SmallSteps}}. */
    private static int[] same(Books b, Map<String, Integer> goal, Map<String, Integer> have, String step) {
        Field f = new Field(b, goal);
        f.inv.putAll(have);
        Progress p = new Progress();
        SmallSteps small = new SmallSteps();
        int n = 0, at = 0, slow = 0;
        for (int round = 1; round <= 200; round++) {
            Plan plan = f.plan(b.planner(), Set.of());
            if (plan.done()) break;
            if (p.round(Progress.left(b.planner(), goal, f.inv, Map.of())) && at == 0) at = round;
            if (small.round(plan) != null && slow == 0) slow = round;
            if (plan.first().toString().equals(step)) n++;
            f.run1(plan.first());
        }
        return new int[] {n, at, slow};
    }
}
