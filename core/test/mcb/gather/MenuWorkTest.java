package mcb.gather;

import static mcb.gather.PlannerTest.cat;
import static mcb.gather.PlannerTest.m;
import static mcb.gather.PlannerTest.n;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The executor against the planner's contract: what {@link MenuWork} (the clicks GatherRun makes) does with a step, on
 * a menu that follows the game's own click rules ({@link FakeMenu}). Each case failed before.
 */
class MenuWorkTest {
    static final List<String> PLANKS = List.of("oak_planks", "birch_planks");
    static final List<String> LOGS = List.of("oak_log", "birch_log");

    static Planner planner() {
        List<Recipe> r = new ArrayList<>();
        r.add(Recipe.craft("oak_planks", true, "oak_planks", 4, n(1, List.of("oak_log"))));
        r.add(Recipe.craft("birch_planks", true, "birch_planks", 4, n(1, List.of("birch_log"))));
        r.add(Recipe.craft("stick", true, "stick", 4, n(2, PLANKS)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, PLANKS)));
        r.add(Recipe.craft("wooden_pickaxe", false, "wooden_pickaxe", 1, cat(n(3, PLANKS), n(2, List.of("stick")))));
        r.add(Recipe.craft("chest", false, "chest", 1, n(8, PLANKS)));
        r.add(Recipe.craft("furnace", false, "furnace", 1, n(8, List.of("cobblestone"))));
        r.add(Recipe.smelt("stone", "stone", List.of("cobblestone"), 200));
        r.add(Recipe.smelt("smooth_stone", "smooth_stone", List.of("stone"), 200));
        r.add(Recipe.smelt("charcoal", "charcoal", LOGS, 200));
        Map<String, List<String>> tools = new HashMap<>();
        tools.put("stone", List.of("wooden_pickaxe"));
        return new Planner(r, Sources.sources(tools), FUEL);
    }

    static final Map<String, Integer> FUEL = fuel();

    static Map<String, Integer> fuel() {
        Map<String, Integer> f = new LinkedHashMap<>();
        f.put("coal", 1600); f.put("charcoal", 1600);
        for (String s : PLANKS) f.put(s, 300);
        for (String s : LOGS) f.put(s, 300);
        return f;
    }

    static final Set<String> FURNACE_NEAR = Set.of(Planner.TABLE, Planner.FURNACE);

    /**
     * A menu with the click rules of the game's AbstractContainerMenu.doClick (left, right, shift click) and, for a
     * furnace, AbstractFurnaceBlockEntity.serverTick. Slots: the station's, then the player's 36. (A shift click always
     * fills from the first slot on; the game fills from the last for outputs, which only changes the order.)
     */
    static final class FakeMenu implements MenuWork.Menu {
        final String[] id;
        final int[] n;
        final int first;   // the player's first slot
        String curId;
        int cur, lit, cook;

        FakeMenu(int first) { this.first = first; id = new String[first + 36]; n = new int[first + 36]; }

        static FakeMenu hand() { return new FakeMenu(9); }      // result, 2x2, armour (the off hand is left out)
        static FakeMenu table() { return new FakeMenu(10); }    // result, 3x3
        static FakeMenu furnace() { return new FakeMenu(3); }   // input, fuel, output

        /** One stack into the player's next free slot. */
        FakeMenu with(String item, int count) {
            for (int i = first; i < id.length; i++) if (n[i] == 0) { set(i, item, count); return this; }
            throw new AssertionError("full");
        }

        static int max(String item) { return item.endsWith("_bed") ? 1 : 64; }

        void set(int i, String item, int count) { id[i] = count > 0 ? item : null; n[i] = count; }

        Map<String, Integer> carriedItems() {
            Map<String, Integer> out = new HashMap<>();
            for (int i = first; i < id.length; i++) if (n[i] > 0) out.merge(id[i], n[i], Integer::sum);
            return out;
        }

        boolean is(List<String> options, int i) { return options.contains(id[i]); }

        @Override public int size() { return id.length; }
        @Override public boolean own(int i) { return i >= first; }
        @Override public int count(int i) { return n[i]; }
        @Override public String id(int i) { return id[i]; }
        @Override public int max(int i) { return max(id[i]); }
        @Override public int carried() { return cur; }
        @Override public boolean lit() { return lit > 0; }
        @Override public void left(int i) { click(i, cur); }
        @Override public void right(int i) { click(i, 1); }

        private void click(int i, int place) {
            if (cur == 0) {
                assertTrue(place == 0, "a right click with an empty hand");
                curId = id[i]; cur = n[i]; set(i, null, 0);
            } else if (n[i] == 0 || id[i].equals(curId)) {
                int k = Math.min(place, max(curId) - n[i]);
                if (k > 0) { set(i, curId, n[i] + k); cur -= k; }
            } else {   // another item: hand and slot change places
                String s = id[i]; int c = n[i];
                set(i, curId, cur);
                curId = s; cur = c;
            }
        }

        @Override public void quickMove(int i) {
            for (int j = first; j < id.length && n[i] > 0; j++) if (id[i].equals(id[j])) {
                int k = Math.min(n[i], max(id[i]) - n[j]);
                if (k > 0) { n[j] += k; set(i, id[i], n[i] - k); }
            }
            for (int j = first; j < id.length && n[i] > 0; j++) if (n[j] == 0) { set(j, id[i], n[i]); set(i, null, 0); }
        }

        /** Burns until the input is gone or the fire is out for lack of fuel. */
        void burn(String output) {
            while (tickFurnace(output)) { }
        }

        boolean tickFurnace(String output) {
            if (lit > 0) lit--;
            if (n[0] == 0) { cook = 0; return false; }
            if (lit == 0) {
                if (n[1] == 0) { cook = Math.max(0, cook - 2); return false; }
                lit = FUEL.get(id[1]);
                set(1, id[1], n[1] - 1);
            }
            if (++cook == 200) { cook = 0; set(2, output, n[2] + 1); set(0, id[0], n[0] - 1); }
            return true;
        }
    }

    static String fill(FakeMenu menu, List<List<String>> slots, int times) { return fill(menu, slots, times, Map.of()); }

    static String fill(FakeMenu menu, List<List<String>> slots, int times, Map<String, Integer> uses) {
        List<Optional<List<String>>> cells = new ArrayList<>();
        for (List<String> s : slots) cells.add(Optional.of(s));
        while (cells.size() < (menu.first == 9 ? 4 : 9)) cells.add(Optional.empty());
        MenuWork.Layout l = MenuWork.layout(menu, cells, times, uses, menu::is);
        assertTrue(l.times() > 0, "nothing affordable");
        return MenuWork.fill(menu, l);
    }

    static String load(FakeMenu menu, Step.Smelt s) {
        return MenuWork.load(menu, i -> menu.is(s.recipe().slots().get(0), i) && (s.uses().isEmpty() || s.uses().containsKey(menu.id[i])), i -> s.fuel().equals(menu.id[i]), s.times(), s.fuelCount());
    }

    // ------------------------------------------------------------------------------------------------------------ fuel

    @Test void aFailedLoadLeavesNothingInTheFurnace() {
        // the next plan is made from what is carried: input left behind is gathered again
        FakeMenu f = FakeMenu.furnace().with("cobblestone", 3).with("oak_planks", 1).with("birch_planks", 1);
        String r = load(f, new Step.Smelt(Recipe.smelt("stone", "stone", List.of("cobblestone"), 200), 3, "oak_planks", 2));
        if (r != null) assertEquals(3, f.carriedItems().getOrDefault("cobblestone", 0), "cobblestone carried after \"" + r + "\"");
    }

    @Test void aBurningFurnaceIsNotAWholeFuel() {
        // cobblestone to stone to smooth stone, 4 of each: 3 planks each (900 ticks for 800); the second smelt starts
        // while the last plank of the first still burns
        Planner p = planner();
        FakeMenu f = FakeMenu.furnace().with("cobblestone", 4).with("oak_planks", 6);
        for (String out : List.of("stone", "smooth_stone")) {
            Step.Smelt s = assertInstanceOf(Step.Smelt.class, p.plan(m("smooth_stone", 4), f.carriedItems(), FURNACE_NEAR, null).first());
            assertNull(load(f, s));
            f.burn(out);
            f.quickMove(2);
            for (int i = 0; i < 10; i++) f.tickFurnace(out);   // closing, planning, opening
        }
        assertEquals(4, f.carriedItems().getOrDefault("smooth_stone", 0), "smooth stone made of 4 cobblestone with 6 planks; left in the furnace: " + f.n[0] + " " + f.id[0]);
    }

    @Test void aSmeltGivenUpLeavesNothingInTheFurnace() {
        FakeMenu f = FakeMenu.furnace();
        f.set(0, "raw_iron", 7);
        f.set(2, "iron_ingot", 1);
        MenuWork.empty(f);
        assertEquals(m("iron_ingot", 1, "raw_iron", 7), f.carriedItems(), "carried after giving the smelt up");
    }

    @Test void fuelForMoreThanAStackIsNotLeftBehind() {
        // 200 stone: 25 coal for the lot; one furnace load is 64
        Planner p = planner();
        Map<String, Integer> goal = m("stone", 200);
        FakeMenu f = FakeMenu.furnace().with("cobblestone", 64).with("cobblestone", 64).with("cobblestone", 64).with("cobblestone", 8).with("coal", 25);
        Step.Smelt s = assertInstanceOf(Step.Smelt.class, p.plan(goal, f.carriedItems(), FURNACE_NEAR, null).first());
        assertEquals("smelt 64 stone (fuel 8 coal)", s.toString());
        assertNull(load(f, s));
        f.burn("stone");
        f.quickMove(2);
        Plan next = p.plan(goal, f.carriedItems(), FURNACE_NEAR, null);
        assertInstanceOf(Step.Smelt.class, next.first(), "all is there for the rest, but " + f.n[1] + " coal stayed in the furnace and the plan is " + next.steps());
    }

    /** Plans, loads and burns until the goal is there; every smelt finds what it names, whatever else is carried. Returns the steps done. */
    private static List<String> smelted(Map<String, Integer> goal, FakeMenu f) {
        List<String> done = new ArrayList<>();
        for (int round = 0; round < 12; round++) {
            Plan plan = planner().plan(goal, f.carriedItems(), FURNACE_NEAR, null);
            if (plan.done()) return done;
            done.add(plan.first().toString());
            if (plan.first() instanceof Step.Smelt s) {
                assertNull(load(f, s), s + " with " + f.carriedItems());
                f.burn(s.recipe().output());
                assertEquals(s.times(), f.n[2], "made by \"" + s + "\"");
                MenuWork.empty(f);
                assertEquals(0, f.n[0] + f.n[1] + f.n[2]);
            } else if (plan.first() instanceof Step.Gather g) f.with(g.item(), g.count());
            else if (plan.first() instanceof Step.Craft c) {
                // (planks of a log: straight into the bag)
                c.uses().forEach((k, n) -> { for (int i = f.first; i < f.id.length && n > 0; i++) if (k.equals(f.id[i])) { int t = Math.min(n, f.n[i]); f.set(i, k, f.n[i] - t); n -= t; } });
                f.with(c.recipe().output(), c.times() * c.recipe().count());
            }
        }
        throw new AssertionError("no end: " + done + " " + f.carriedItems());
    }

    /** The cabin: 4 planks to burn, 3 of one kind and 2 of the 50 the build does not need. Its own 48 stay. */
    @Test void theBuildsOwnPlanksAreNotBurnt() {
        FakeMenu f = FakeMenu.furnace().with("oak_planks", 50).with("birch_planks", 3).with("cobblestone", 6);
        List<String> done = smelted(m("oak_planks", 48, "stone", 6), f);
        assertTrue(f.carriedItems().get("oak_planks") >= 48, done.toString());
        assertEquals(6, f.carriedItems().get("stone"));
    }

    /** A cabin: 55 planks to burn, 32 of one kind and 24 of the other. */
    @Test void fiftyFivePlanksOfTwoKinds() {
        FakeMenu f = FakeMenu.furnace().with("oak_planks", 32).with("birch_planks", 24).with("cobblestone", 64).with("cobblestone", 18);
        smelted(m("stone", 82), f);
        assertEquals(82, f.carriedItems().get("stone"));
    }

    /** Fuel to the tick in both loads: none stays raw (the flame of the first load is not counted for the second). */
    @Test void exactFuelForMoreThanAStack() {
        FakeMenu f = FakeMenu.furnace().with("oak_planks", 64).with("oak_planks", 1).with("cobblestone", 64).with("cobblestone", 32);
        assertEquals(List.of("smelt 64 stone (fuel 43 oak_planks)", "smelt 32 stone (fuel 22 oak_planks)"), smelted(m("stone", 96), f));
        assertEquals(m("stone", 96), f.carriedItems());
    }

    /** Two kinds of input: a load each, with fuel for each. */
    @Test void twoKindsOfInput() {
        FakeMenu f = FakeMenu.furnace().with("oak_log", 2).with("birch_log", 1).with("oak_planks", 3);
        assertEquals(List.of("smelt 2 charcoal (fuel 2 oak_planks)", "smelt 1 charcoal (fuel 1 oak_planks)"), smelted(m("charcoal", 3), f));
        assertEquals(m("charcoal", 3), f.carriedItems());
    }

    // ------------------------------------------------------------------------------------------------------ mixed kinds

    @Test void aFurnaceSlotIsLoadedWithWhatTheStepSays() {
        // 2 charcoal, any log; the first stack found has 1
        FakeMenu f = FakeMenu.furnace().with("oak_log", 1).with("birch_log", 30).with("oak_planks", 2);
        Step.Smelt s = assertInstanceOf(Step.Smelt.class, planner().plan(m("charcoal", 2), f.carriedItems(), FURNACE_NEAR, null).first());
        assertNull(load(f, s));
        assertEquals(s.times(), f.count(0), "logs in the furnace for \"" + s + "\"");
    }

    @Test void whatIsAffordableCanBeLaidOut() {
        // sticks twice need 2 planks in each of 2 cells; a cell holds one kind
        FakeMenu g = FakeMenu.hand().with("oak_planks", 1).with("birch_planks", 3);
        assertNull(fill(g, n(2, PLANKS), 2));
    }

    @Test void twoChestsFromTwoKindsOfPlanks() {
        // the same three times over, each time all put back as the executor does: "the same failure thrice ends the run"
        Map<String, Integer> have = m("oak_planks", 9, "birch_planks", 7);
        Step.Craft c = assertInstanceOf(Step.Craft.class, planner().plan(m("chest", 2), have, FURNACE_NEAR, null).first());
        assertEquals("craft chest x2 (2)", c.toString());
        FakeMenu g = FakeMenu.table().with("oak_planks", 9).with("birch_planks", 7);
        List<String> results = new ArrayList<>();
        for (int round = 0; round < 3; round++) {
            String r = fill(g, c.recipe().slots(), c.times(), c.uses());
            if (r == null) return;
            results.add(r);
            for (int i = 1; i <= 9; i++) if (g.count(i) > 0) g.quickMove(i);
        }
        fail("16 planks, 2 chests, every round: " + results);
    }

    @Test void theGoalsOwnItemsAreNotUsedForAnyKindSlots() {
        // "The goal's own items are set aside before anything else may use them": the oak is the build's, the birch spare
        Planner p = planner();
        Map<String, Integer> goal = m("oak_planks", 4, "crafting_table", 1);
        FakeMenu g = FakeMenu.hand().with("oak_planks", 4).with("birch_planks", 4);
        Plan plan = p.plan(goal, g.carriedItems(), Set.of(), null);
        assertEquals("[craft crafting_table x1 (1)]", plan.steps().toString());
        assertNull(fill(g, ((Step.Craft) plan.first()).recipe().slots(), 1, ((Step.Craft) plan.first()).uses()));
        for (int i = 1; i <= 4; i++) g.set(i, null, 0);   // crafted
        g.with("crafting_table", 1);
        Plan after = p.plan(goal, g.carriedItems(), Set.of(), null);
        assertTrue(after.done(), "after the plan's only step there is still " + after.steps());
    }

    // ------------------------------------------------------------------------------------------------------------ craft

    @Test void aCraftThatMadeNothingIsNotDone() {
        // no room for the output (36 slots taken): the count never rises; "ok" resets the failure count, so the same
        // step comes again for ever
        for (int wait = 0; wait <= 200; wait++) assertNotEquals("ok", MenuWork.craftEnd(wait, true, 0, 0, false, 0), "after " + wait + " ticks with nothing made");
    }

    @Test void aCraftTheServerIsSlowWithIsNoFailure() {
        // there is room: a server that hangs for 10 s is planned round again, not three failures and the end of the run
        assertNull(MenuWork.craftEnd(59, true, 0, 0, true, 0));
        assertEquals("ok", MenuWork.craftEnd(60, true, 0, 0, true, 0));
        // but not for ever: the game may refuse the recipe (gamerule limited_crafting)
        assertNotEquals("ok", MenuWork.craftEnd(60, true, 0, 0, true, 10));
    }

    @Test void elevenBedsAreDyedInSeveralGoes() {
        // unstackable input: only one a cell, the rest another time
        FakeMenu g = FakeMenu.hand().with("red_dye", 11);
        for (int i = 0; i < 11; i++) g.with("white_bed", 1);
        assertNull(fill(g, List.of(List.of("red_dye"), List.of("white_bed")), 11));
    }
}
