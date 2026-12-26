package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Spare tools planned ahead: the wear of a whole plan is counted, and what the tools it wears out are made of is got before the dig. The runs are
 * {@link FasterToolTest.Run}'s, with every table left behind.
 */
class SpareToolTest {
    static Planner spares() { Planner p = FasterToolTest.on(); p.spareTools = true; return p; }

    static Map<String, Integer> m(Object... kv) { return PlannerTest.m(kv); }

    static FasterToolTest.Run run(Planner p, Map<String, Integer> goal, Map<String, Integer> have) {
        FasterToolTest.Run r = new FasterToolTest.Run(p, goal).have(have);
        r.tableLeft = true;
        r.run(400);
        return r;
    }

    /** How often it went back for wood after the first {@code n} blocks of the dig. */
    static long backForWood(FasterToolTest.Run r, String dig) {
        int from = 0;
        while (from < r.log.size() && !r.log.get(from).matches("gather \\d{3,} " + dig + ".*")) from++;
        return r.log.stream().skip(from).filter(x -> x.startsWith("gather") && x.contains("log")).count();
    }

    @Test void theWoodForAllThePickaxesComesBeforeTheDig() {
        Map<String, Integer> goal = m("cobblestone", 1500);
        FasterToolTest.Run before = run(FasterToolTest.on(), goal, m()), now = run(spares(), goal, m());
        assertTrue(backForWood(before, "cobblestone") >= 2, "the fault: " + before.log);
        assertEquals(0, backForWood(now, "cobblestone"), now.log.toString());
        assertTrue(now.dug("stone with wooden_pickaxe") <= 59, now.dug.toString());
        // 12 stone pickaxes, one wooden, 4 tables: 26 sticks and 19 planks, about 9 logs; no wood for wooden ones (it brought 29)
        int logs = now.dug.entrySet().stream().filter(e -> e.getKey().startsWith("oak_log")).mapToInt(Map.Entry::getValue).sum();
        assertTrue(logs <= 12, logs + " logs: " + now.log);
    }

    @Test void theSpareForAnIronPickaxeIsOfStone() {
        Planner p = spares();
        p.usesLeft = Map.of("iron_pickaxe", 100);
        List<String> plan = FasterToolTest.plan(p, m("cobblestone", 300), m("iron_pickaxe", 1), m());
        assertTrue(plan.stream().anyMatch(x -> x.startsWith("craft stick")), plan.toString());
        assertTrue(plan.indexOf("gather 300 cobblestone") == plan.size() - 1, plan.toString());
    }

    @Test void aWornPickaxeCarriedDoesNotPassForANewOne() {
        // 20 blocks left in the only pickaxe, 100 to dig: sticks and a table's planks first
        Planner p = spares();
        p.usesLeft = Map.of("stone_pickaxe", 20);
        List<String> plan = FasterToolTest.plan(p, m("cobblestone", 100), m("stone_pickaxe", 1), m());
        assertTrue(plan.get(0).contains("log"), plan.toString());
        p.usesLeft = Map.of("stone_pickaxe", 131);
        assertEquals(List.of("gather 100 cobblestone"), FasterToolTest.plan(p, m("cobblestone", 100), m("stone_pickaxe", 1), m()));
    }

    @Test void nothingMoreForADigTheToolsLastFor() {
        for (Map<String, Integer> goal : List.of(m("cobblestone", 64), m("oak_log", 20), m("dirt", 40)))
            assertEquals(FasterToolTest.plan(FasterToolTest.on(), goal, m(), m()), FasterToolTest.plan(spares(), goal, m(), m()), goal.toString());
    }

    @Test void theAxesTakeTheirCobblestoneAlong() {
        Map<String, Integer> goal = m("oak_log", 1200);
        FasterToolTest.Run now = run(spares(), goal, m());
        int big = 0;
        while (!now.log.get(big).matches("gather \\d{3,} (oak|any)_log.*")) big++;
        assertEquals(0, now.log.stream().skip(big).filter(x -> x.startsWith("gather") && x.contains("cobblestone")).count(), now.log.toString());
        assertTrue(now.dug("oak_log with ") + now.dug("oak_log with null") < 60, now.dug.toString());
    }

    @Test void theCobblestoneForAllTheToolsComesInOneGo() {
        List<String> plan = FasterToolTest.plan(FasterToolTest.on(), m("cobblestone", 156, "oak_planks", 9, "dirt", 132), m("wooden_pickaxe", 1, "stick", 4, "crafting_table", 1), m());
        assertTrue(plan.stream().anyMatch(x -> x.contains("stone_pickaxe")) && plan.stream().anyMatch(x -> x.contains("stone_shovel")), plan.toString());
        // the tools', then the goal's
        assertEquals(2, plan.stream().filter(x -> x.startsWith("gather") && x.contains("cobblestone")).count(), plan.toString());
    }

    @Test void aSmallBuildMakesNoToolItCanDoWithout() {
        // the tower and the cabin that were lost with one: 30 s and 18 s to be saved
        Map<String, Integer> have = m("wooden_pickaxe", 1, "stick", 4, "crafting_table", 1);
        for (Map<String, Integer> goal : List.of(m("cobblestone", 50, "oak_planks", 9, "dirt", 32), m("dirt", 50)))
            assertTrue(!FasterToolTest.plan(spares(), goal, have, m()).toString().contains("stone_"), goal.toString());
    }

    @Test void aToolIsNotTakenInHandForOneBlock() {
        DigSpeeds d = FasterToolTest.speeds();
        Planner p = spares();
        assertEquals(null, d.worthHolding(p.sources().get("sand"), 1, List.of("stone_shovel")));
        assertEquals("stone_shovel", d.worthHolding(p.sources().get("sand"), 64, List.of("stone_shovel")));
        assertEquals("stone_pickaxe", d.worthHolding(p.sources().get("cobblestone"), 3, List.of("stone_pickaxe", "wooden_pickaxe")));
    }

    /** The spares of this very plan, first option of each: "stick x4". */
    static java.util.Set<String> spares(Planner p, Map<String, Integer> have, Map<String, Integer> left, Step... steps) {
        p.usesLeft = left;
        java.util.Set<String> out = new java.util.TreeSet<>();
        p.spares(new Plan(List.of(steps), Map.of(), Map.of()), have).forEach((o, n) -> out.add(o.get(0) + " x" + n));
        return out;
    }

    static Step dig(Planner p, String item, int n) { return new Step.Gather(item, n, p.sources().get(item)); }

    @Test void theCount() {
        Planner p = spares();
        java.util.Set<String> none = java.util.Set.of(), one = java.util.Set.of("stick x2", "oak_planks x4"), two = java.util.Set.of("stick x4", "oak_planks x4"), three = java.util.Set.of("stick x6", "oak_planks x4");
        Map<String, Integer> stone = m("stone_pickaxe", 1);
        // a tenth on top: 100 uses do for 90 blocks, not for 95
        assertEquals(none, spares(p, stone, m("stone_pickaxe", 100), dig(p, "cobblestone", 90)));
        assertEquals(one, spares(p, stone, m("stone_pickaxe", 100), dig(p, "cobblestone", 95)));
        // the iron one's next is of stone: 330 less 100 is two of them
        assertEquals(two, spares(p, m("iron_pickaxe", 1), m("iron_pickaxe", 100), dig(p, "cobblestone", 300)));
        // the wooden one left over is not what the dig goes on with: 407 less 131 is three
        assertEquals(three, spares(p, m("stone_pickaxe", 1, "wooden_pickaxe", 1), m(), dig(p, "cobblestone", 370)));
        // what the first dig leaves of a spare does for the next (55 and 55 of one)
        assertEquals(one, spares(p, stone, m("stone_pickaxe", 1), dig(p, "cobblestone", 50), dig(p, "cobblestone", 50)));
        assertEquals(three, spares(p, stone, m("stone_pickaxe", 1), dig(p, "cobblestone", 50), dig(p, "cobblestone", 200)));
        // out of a chest it counts as well
        assertEquals(none, spares(p, m("stone_pickaxe", 1), m("stone_pickaxe", 10), new Step.Take("stone_pickaxe", 1), dig(p, "cobblestone", 100)));
        // an axe's cobblestone is not dug with it, its wood is
        assertEquals(java.util.Set.of("cobblestone x3"), spares(p, m("stone_axe", 1), m("stone_axe", 10), dig(p, "oak_log", 100)));
        // a few blocks of dirt are dug by hand
        assertEquals(none, spares(p, m("stone_shovel", 1), m("stone_shovel", 10), dig(p, "dirt", 14)));
    }

    /** A planner that knows diamonds and obsidian. */
    static Planner deep() {
        Planner p = PortalKitTest.planner();
        DigSpeeds d = FasterToolTest.speeds();
        Map<String, Map<String, Integer>> t = new java.util.HashMap<>(d.ticks());
        for (String b : p.sources().get("diamond").blocks()) t.put(b, FasterToolTest.dig(3.0, true, "_pickaxe"));
        p.digSpeeds = new DigSpeeds(t, d.uses());
        p.spareTools = true;
        return p;
    }

    @Test void aWornIronPickaxeForDiamondsHasASpareToo() {
        Planner p = deep();
        assertEquals(java.util.Set.of("iron_ingot x6", "stick x4", PortalKitTest.PLANKS.get(0) + " x4"), spares(p, m("iron_pickaxe", 1), m("iron_pickaxe", 5), dig(p, "diamond", 40)));
        assertEquals(java.util.Set.of(), spares(p, m("iron_pickaxe", 1), m("iron_pickaxe", 200), dig(p, "diamond", 40)));
        p.usesLeft = m("iron_pickaxe", 5);
        List<String> plan = FasterToolTest.plan(p, m("diamond", 40), m("iron_pickaxe", 1), m());
        assertEquals("gather 40 diamond", plan.get(plan.size() - 1), plan.toString());
        assertTrue(plan.stream().anyMatch(x -> x.contains("raw_iron")), plan.toString());
        // the ingots there already: only wood
        plan = FasterToolTest.plan(p, m("diamond", 40), m("iron_pickaxe", 1, "iron_ingot", 12), m());
        assertTrue(plan.size() > 1 && plan.stream().noneMatch(x -> x.contains("raw_iron")), plan.toString());
    }

    @Test void aGoalWithObsidianKeepsItsOrder() {
        for (Map<String, Integer> have : List.of(m(), m("cobblestone", 50, "oak_log", 5), m("iron_pickaxe", 1, "cobblestone", 100)))
            assertEquals(FasterToolTest.plan(PortalKitTest.planner(), m("obsidian", 10, "cobblestone", 200, "oak_log", 64), have, m()),
                FasterToolTest.plan(deep(), m("obsidian", 10, "cobblestone", 200, "oak_log", 64), have, m()), have.toString());
        Planner n = PortalKitTest.planner(true);
        n.digSpeeds = FasterToolTest.speeds();
        assertEquals(FasterToolTest.plan(PortalKitTest.planner(true), m("cobblestone", 900), m("cobblestone", 50), m()), FasterToolTest.plan(n, m("cobblestone", 900), m("cobblestone", 50), m()));
    }

    @Test void atMostAStackOfEach() {
        FasterToolTest.Run r = new FasterToolTest.Run(spares(), m("cobblestone", 9000));
        r.tableLeft = true;
        int most = 0;
        r.run(400);
        for (String x : r.log) if (x.startsWith("craft stick")) most = Math.max(most, Integer.parseInt(x.replaceAll(".*\\((\\d+)\\).*", "$1")));
        assertTrue(most <= 80, most + " sticks at once");
        // 76 pickaxes: back for wood three or four times, not at every fourth of them
        assertTrue(backForWood(r, "cobblestone") <= 6, r.log.toString());
    }

    @Test void whatIsCarriedForSparesIsNotGotAgain() {
        // enough sticks and planks for all of them: straight to the dig
        List<String> plan = FasterToolTest.plan(spares(), m("cobblestone", 1000), m("stone_pickaxe", 1, "stick", 64, "oak_planks", 64), m());
        assertTrue(plan.stream().noneMatch(x -> x.startsWith("gather") && x.contains("log")), plan.toString());
    }

    @Test void madeUpGoalsEndAndCostNoMore() {
        Random rnd = new Random(1224);
        long on = 0, sp = 0;
        int wood = 0;
        for (int i = 0; i < 400; i++) {
            Map<String, Integer> goal = FasterToolOffTest.some(rnd, FasterToolOffTest.GOALS, 5, 600), have = FasterToolOffTest.some(rnd, FasterToolOffTest.HAVE, 5, 60);
            goal.remove("white_wool");
            for (String s : List.of("furnace", "crafting_table", "chest")) goal.computeIfPresent(s, (k, n) -> 1 + n % 3);
            boolean left = rnd.nextBoolean();
            FasterToolTest.Run a = new FasterToolTest.Run(FasterToolTest.on(), goal).have(have), b = new FasterToolTest.Run(spares(), goal).have(have);
            a.tableLeft = b.tableLeft = left;
            int ra = a.run(400), rb = b.run(400);
            assertTrue(rb <= ra + 20, goal + " " + have + ": " + ra + " rounds, with spares " + rb + " " + b.log);
            assertTrue(FasterToolTest.reckoned(b) <= FasterToolTest.reckoned(a) + 1500, goal + " " + have + ": " + FasterToolTest.reckoned(a) + " ticks " + a.log + "\n with spares " + FasterToolTest.reckoned(b) + " " + b.log);
            on += FasterToolTest.reckoned(a);
            sp += FasterToolTest.reckoned(b);
            if (b.moves < a.moves) wood++;
        }
        System.out.println("400 goals: " + on + " ticks with faster tools, " + sp + " with spares too; fewer changes of place in " + wood);
        assertTrue(sp <= on * 1.002, on + " ticks, with spares " + sp);
    }
}
