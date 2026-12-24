package mcb.gather.recover;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import mcb.gather.Books;
import mcb.gather.Recipe;
import mcb.gather.Step;
import mcb.gather.recover.Recovery.Move;
import mcb.gather.recover.Recovery.Rung;
import org.junit.jupiter.api.Test;

/** A failed step is followed by another way on, never by the same again, and a run ends with everything or with a list of what is missing. */
class RecoveryTest {
    static final Books FEW = Books.few();

    static Map<String, Integer> m(Object... kv) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], (Integer) kv[i + 1]);
        return out;
    }

    static boolean sand(Step s) { return s instanceof Step.Gather g && g.anyOf().contains("sand"); }

    /** The rungs in the order taken; several places in a row for the same trouble count as one. */
    static List<Rung> rungs(Field f) {
        List<Rung> out = new ArrayList<>();
        for (Move w : f.moves) if (w.rung() != Rung.ELSEWHERE || out.isEmpty() || out.get(out.size() - 1) != Rung.ELSEWHERE) out.add(w.rung());
        return out;
    }

    static Set<String> left(Field f) { return f.end.left().stream().map(Recovery.Left::item).collect(Collectors.toSet()); }

    @Test void withoutSandTheWoodIsStillFetched() {
        Field.Trouble noSand = (s, f) -> sand(s) ? "Baritone found no sand/red_sand to mine" : null;
        Map<String, Integer> goal = m("glass", 2, "oak_door", 3);

        Field today = new Field(FEW, goal);
        today.trouble = noSand;
        assertEquals("Baritone found no sand/red_sand to mine", today.threeStrikes(100));
        assertEquals(0, today.has("oak_door"), "(control) today the run ends before the wood");

        Field f = new Field(FEW, goal);
        f.trouble = noSand;
        f.run(Field.recovery(FEW), 100);
        assertTrue(f.has("oak_door") >= 3, f.log.toString());
        assertEquals(Set.of("glass"), left(f), "glass waits with its sand, the doors do not");
        assertEquals("It found no sand or red sand it may dig near here.", f.end.left().get(0).what());
        assertFalse(f.atHome, "nothing is built without the glass");
        assertTrue(f.end.onlyLeft(), "all else is there: the player can be asked");
        assertEquals(List.of(Rung.ELSEWHERE, Rung.SET_ASIDE, Rung.START_FRESH), rungs(f).subList(0, 3), f.log.toString());
    }

    @Test void whatWasSetAsideWorksOnTheSecondVisit() {
        Field f = new Field(FEW, m("glass", 2, "oak_door", 3));
        f.trouble = (s, w) -> sand(s) && w.has("oak_door") < 3 ? "no sand/red_sand gathered in 3 minutes" : null;
        f.run(Field.recovery(FEW), 100);
        assertNull(f.end, f.log.toString());
        assertTrue(f.hasAll() && f.atHome);
    }

    @Test void anotherSourceIsTakenWhenThereIsOne() {
        // torches of charcoal; when that does not work, of coal
        Field f = new Field(FEW, m("torch", 4));
        f.trouble = (s, w) -> s instanceof Step.Smelt ? "the furnace did not open" : null;
        assertTrue(f.plan(FEW.planner(), Set.of()).steps().stream().anyMatch(s -> s instanceof Step.Smelt), "(control) charcoal is the cheaper way");
        assertEquals("the furnace did not open", copy(f).threeStrikes(50));
        f.run(Field.recovery(FEW), 100);
        assertNull(f.end, f.log.toString());
        assertEquals(List.of(Rung.ELSEWHERE, Rung.START_FRESH, Rung.OTHER_WAY), rungs(f), f.log.toString());
        assertTrue(f.log.stream().anyMatch(l -> l.startsWith("gather") && l.endsWith(" coal")), f.log.toString());
    }

    @Test void noWayOutOfTheBaseIsAboutThePlaceNotTheItem() {
        Field f = new Field(FEW, m("oak_door", 3, "cobblestone", 8));
        f.trouble = (s, w) -> s instanceof Step.Gather ? "could not walk out of the base" : null;
        f.run(Field.recovery(FEW), 100);
        assertEquals(List.of(Rung.ELSEWHERE, Rung.START_FRESH, Rung.STOP), rungs(f), f.log.toString());
        assertEquals(Set.of("oak_door", "cobblestone"), left(f));
        assertEquals("It found no way out of your base.", f.end.left().get(0).what());
        assertFalse(f.end.onlyLeft());
    }

    @Test void aFailedWalkHomeHasOtherWays() {
        Field.Trouble twice = new Field.Trouble() {
            int n;
            @Override public String why(Step s, Field f) { return s == null && n++ < 2 ? "could not walk back to where it started (14 blocks away, y 70 vs 64)" : null; }
        };
        Field today = new Field(FEW, m("dirt", 5));
        today.trouble = twice;
        assertNotNull(today.threeStrikes(20), "(control) today one failed walk ends the run");
        Field f = new Field(FEW, m("dirt", 5));
        f.trouble = (s, w) -> twice.why(s, w);
        f.run(Field.recovery(FEW), 20);
        assertNull(f.end, f.log.toString());
        assertTrue(f.atHome);

        Field never = new Field(FEW, m("dirt", 5));
        never.trouble = (s, w) -> s == null ? "could not walk back to where it started (14 blocks away, y 70 vs 64)" : null;
        never.run(Field.recovery(FEW), 20);
        assertEquals(List.of(Rung.ELSEWHERE, Rung.OTHER_WAY, Rung.STOP), rungs(never));
        assertEquals(List.of(), never.end.left(), "nothing is missing");
        assertTrue(never.end.say().contains("no way back"), never.end.say());
    }

    @Test void aTextNobodyKnowsGetsTheSameLadder() {
        Field f = new Field(FEW, m("glass", 2, "oak_door", 3));
        f.trouble = (s, w) -> sand(s) ? "java.lang.Whatever: 42" : null;
        f.run(Field.recovery(FEW), 100);
        assertEquals(List.of(Rung.ELSEWHERE, Rung.SET_ASIDE), rungs(f).subList(0, 2));
        assertTrue(f.has("oak_door") >= 3);
        assertTrue(f.end.left().get(0).what().contains("java.lang.Whatever: 42"));
    }

    @Test void onlyWhatWasSetAsideIsLeft() {
        Field f = new Field(FEW, m("glass", 2));
        f.trouble = (s, w) -> sand(s) ? "Baritone found no sand/red_sand to mine" : null;
        f.run(Field.recovery(FEW), 50);
        assertTrue(f.end.stop());
        assertEquals(Set.of("glass"), left(f));
        assertFalse(rungs(f).contains(Rung.SET_ASIDE), "there is nothing else to do: " + rungs(f));
    }

    @Test void theTimeLimitCutsTheRetriesShort() {
        Field f = new Field(FEW, m("glass", 2, "oak_door", 3));
        f.trouble = (s, w) -> { if (!sand(s)) return null; w.now += 30 * 60_000L; return "no sand/red_sand gathered in 3 minutes"; };
        Recovery r = Field.recovery(FEW);
        f.run(r, 100);
        // the first try elsewhere had its 30 minutes: no third place, no walk home for it alone
        assertEquals(List.of(Rung.ELSEWHERE, Rung.SET_ASIDE), rungs(f).subList(0, 2), f.log.toString());
        assertEquals(1, rungs(f).stream().filter(x -> x == Rung.START_FRESH).count());

        Recovery one = Field.recovery(FEW);
        Move w = one.failed(null, Failure.of("could not walk to the build site", null), new Recovery.Place(0, 64, 0), f::plan, 1_000);
        assertFalse(one.overtime(1_000 + Recovery.Limits.DEFAULT.rungMs()));
        assertTrue(one.overtime(w.until() + 1));
        one.worked(FEW.planner().plan(m("dirt", 1), Map.of(), Set.of(), null).first(), f.inv, f::plan);
        assertFalse(one.overtime(w.until() + 1), "it got something: no hurry");
    }

    @Test void anItemsTimeEndsTheSearchForOtherPlaces() {
        Recovery r = new Recovery(FEW.recipes(), FEW.sources(), FEW.fuel(), new Recovery.Limits(32, 100, 10 * 60_000L, 25 * 60_000L, 3));
        Field f = new Field(FEW, m("sand", 9, "oak_door", 3));
        Step dig = f.plan(FEW.planner(), Set.of()).steps().stream().filter(RecoveryTest::sand).findFirst().orElseThrow();
        Failure none = Failure.of("no sand gathered in 3 minutes", dig);
        for (int i = 0; i < 3; i++) assertEquals(Rung.ELSEWHERE, r.failed(dig, none, new Recovery.Place(100 * i, 64, 0), f::plan, i * 10 * 60_000L).rung());
        assertEquals(Rung.SET_ASIDE, r.failed(dig, none, new Recovery.Place(900, 64, 0), f::plan, 30 * 60_000L).rung(), "30 minutes for the sand alone");
    }

    @Test void gettingTheItemStartsTheLadderAgain() {
        Recovery r = Field.recovery(FEW);
        Field f = new Field(FEW, m("sand", 9));
        Step dig = f.plan(FEW.planner(), Set.of()).first();
        Failure none = Failure.of("Baritone found no sand to mine", dig);
        Recovery.Place here = new Recovery.Place(0, 64, 0);
        assertEquals(Rung.ELSEWHERE, r.failed(dig, none, here, f::plan, 0).rung());
        assertNotEquals(Rung.ELSEWHERE, r.failed(dig, none, new Recovery.Place(20, 70, 5), f::plan, 0).rung(), "20 blocks on is the same place");
        f.inv.put("sand", 5);
        r.worked(dig, f.inv, f::plan);
        assertEquals(Rung.ELSEWHERE, r.failed(dig, none, here, f::plan, 0).rung());
    }

    @Test void afterADeathItGoesOnThreeTimes() {
        Field f = new Field(FEW, m("dirt", 9));
        Recovery r = Field.recovery(FEW);
        Failure died = Failure.of("the player died", null);
        for (int i = 0; i < 3; i++) {
            assertEquals(Rung.START_FRESH, r.failed(null, died, f.place(), f::plan, 0).rung(), "death " + (i + 1));
            r.worked(f.plan(FEW.planner(), Set.of()).first(), f.inv, f::plan);
        }
        assertTrue(r.failed(null, died, f.place(), f::plan, 0).stop(), "the fourth, whatever was got in between");
    }

    @Test void theOwnerAndLavaEndTheRun() {
        Field f = new Field(FEW, m("oak_door", 3));
        Step s = f.plan(FEW.planner(), Set.of()).first();
        for (String t : List.of("you pressed forward", "lava or fire next to the bot six times in 10 minutes: stopping before it dies", "left the world"))
            assertTrue(Field.recovery(FEW).failed(s, Failure.of(t, s), new Recovery.Place(0, 0, 0), f::plan, 0).stop(), t);
    }

    @Test void aStationMadeAgainAndAgainIsNoProgress() {
        for (var goal : List.of(m("oak_door", 3), m("glass", 2, "oak_door", 3))) {
            Field f = new Field(FEW, goal);
            f.trouble = (s, w) -> s instanceof Step.Craft c && c.recipe().station() == Recipe.Station.TABLE ? "could not walk to the crafting_table at 1, 2, 3 (a new one next time)" : null;
            f.run(Field.recovery(FEW), 300);
            assertTrue(left(f).contains("oak_door"), f.log.toString());
        }
        Field f = new Field(FEW, m("glass", 2, "oak_door", 3));
        f.trouble = (s, w) -> s instanceof Step.Smelt ? "could not walk to the furnace" : null;
        f.run(Field.recovery(FEW), 300);
        assertEquals(Set.of("glass"), left(f), f.log.toString());
    }

    @Test void blocksUsedUpOnTheWayHomeAreNoProgress() {
        Field f = new Field(FEW, m("dirt", 32));
        f.climbs = 2;
        f.trouble = (s, w) -> s == null ? "could not walk back to where it started (14 blocks away, y 70 vs 64)" : null;
        f.run(Field.recovery(FEW), 100);
        assertTrue(f.end.say().contains("no way back"), f.end.say());
    }

    @Test void theRestHasNoTimeLimit() {
        Field f = new Field(FEW, m("glass", 2, "oak_door", 3));
        Recovery r = Field.recovery(FEW);
        f.trouble = (s, w) -> {
            if (sand(s)) return "Baritone found no sand/red_sand to mine";
            // (12 minutes for the logs, and the caller asks whether the way on has had its time)
            if (rungs(w).contains(Rung.SET_ASIDE) && s instanceof Step.Gather) { w.now += 12 * 60_000L; if (r.overtime(w.now)) return "Baritone found no sand/red_sand to mine"; }
            return null;
        };
        f.run(r, 100);
        assertEquals(Set.of("glass"), left(f), f.log.toString());
        assertTrue(f.has("oak_door") >= 3);
    }

    @Test void withoutStoneThereIsNoFurnaceEither() {
        Field f = new Field(FEW, m("torch", 7));
        f.inv.put("wooden_pickaxe", 1);
        f.trouble = (s, w) -> s instanceof Step.Gather g && g.anyOf().contains("cobblestone") ? "Baritone found no stone to mine" : null;
        f.run(Field.recovery(FEW), 100);
        assertNull(f.end, "torches of coal need no furnace: " + f.log);
    }

    @Test void everyMissingItemHasItsOwnCause() {
        Field f = new Field(FEW, m("white_wool", 3, "glass", 2, "oak_door", 3));
        f.trouble = (s, w) -> sand(s) ? "Baritone found no sand/red_sand to mine" : null;
        f.run(Field.recovery(FEW), 100);
        for (Recovery.Left l : f.end.left()) assertEquals(l.item().equals("glass"), l.what().contains("sand"), l.toString());
        assertEquals(Set.of("white_wool", "glass"), left(f));

        // a table that did not open once, and then did, is not why the wool is missing
        Field g = new Field(FEW, m("white_wool", 3, "oak_door", 3));
        g.trouble = (s, w) -> s instanceof Step.Craft c && c.recipe().station() == Recipe.Station.TABLE && w.moves.isEmpty() ? "the crafting_table did not open" : null;
        g.run(Field.recovery(FEW), 100);
        assertEquals(List.of(Rung.ELSEWHERE, Rung.STOP), rungs(g), g.log.toString());
        assertFalse(g.end.say().contains("table"), g.end.say());
    }

    @Test void shutInItStillMakesWhatItCan() {
        Field f = new Field(FEW, m("cobblestone", 8, "oak_planks", 4));
        f.inv.putAll(m("oak_log", 2, "wooden_pickaxe", 1));
        f.trouble = (s, w) -> s instanceof Step.Gather ? "could not walk out of the base" : null;
        f.run(Field.recovery(FEW), 100);
        assertTrue(f.has("oak_planks") >= 4, f.log.toString());
        assertEquals(Set.of("cobblestone"), left(f));
        assertEquals("It found no way out of your base.", f.end.left().get(0).what());
    }

    @Test void noWayToAnyTableLeavesWhatNeedsNone() {
        for (String why : List.of("could not walk to the crafting_table at 1, 2, 3 (a new one next time)", "no room to put down a crafting_table")) {
            Field f = new Field(FEW, m("oak_door", 1, "stone_pickaxe", 1, "furnace", 1, "chest", 1, "dirt", 5, "sand", 3));
            f.trouble = (s, w) -> s instanceof Step.Craft c && c.recipe().station() == Recipe.Station.TABLE ? why : null;
            f.run(Field.recovery(FEW), 200);
            assertTrue(f.has("dirt") >= 5 && f.has("sand") >= 3, f.log.toString());
            assertEquals(Set.of("oak_door", "stone_pickaxe", "furnace", "chest"), left(f));
        }
    }

    /** Every second gather of {@code item} brings 4, the others fail. */
    static Field.Trouble everySecond(String item, java.util.function.Consumer<Field> also) {
        int[] n = {0};
        return (s, w) -> {
            if (!(s instanceof Step.Gather g) || !g.anyOf().contains(item)) return null;
            if (n[0]++ % 2 == 0) return "no " + g.label() + " gathered in 3 minutes";
            w.inv.merge(g.item(), 4 - g.count(), Integer::sum);
            also.accept(w);
            return null;
        };
    }

    @Test void slowProgressKeepsStartingTheLadderAgain() {
        // the goal raised on the way: more dirt than ever is carried, though more is left to do than before
        Map<String, Integer> goal = m("dirt", 40);
        Field f = new Field(FEW, goal);
        f.trouble = everySecond("dirt", w -> { if (w.has("dirt") >= 32) goal.put("dirt", 100); });
        f.run(Field.recovery(FEW), 400);
        assertNull(f.end, f.log.toString());

        // storage that names planks and gives none
        Field g = new Field(FEW, m("oak_planks", 256));
        g.store.put("oak_planks", 256);
        Field.Trouble slow = everySecond("oak_log", w -> { });
        g.trouble = (s, w) -> s instanceof Step.Take ? "could not take anything out of storage" : slow.why(s, w);
        g.run(Field.recovery(FEW), 1000);
        assertNull(g.end, g.log.toString());
    }

    @Test void storageThatGivesNothingHidesNoProgress() {
        // planks and doors, all of them in storage and none to be had there: the planks use up the logs, and the doors' logs start from nothing
        Field f = new Field(FEW, m("oak_planks", 128, "oak_door", 60));
        f.store.putAll(f.goal);
        Field.Trouble slow = everySecond("oak_log", w -> { });
        f.trouble = (s, w) -> s instanceof Step.Take ? "could not take anything out of storage" : slow.why(s, w);
        f.run(Field.recovery(FEW), 2000);
        assertNull(f.end, f.log.toString());
    }

    @Test void aDeathCountsOnceAndTheLadderStartsAgain() {
        Field f = new Field(FEW, m("sand", 40));
        Recovery r = Field.recovery(FEW);
        boolean[] dead = {false};
        f.trouble = everySecond("sand", w -> { });
        for (int i = 0; i < 400 && f.has("sand") < 40; i++) {
            if (!dead[0] && f.has("sand") >= 32) {
                dead[0] = true;
                f.inv.clear();
                assertEquals(0, r.failed(null, Failure.of("the player died", null), f.place(), f::plan, f.now).until(), "nothing to report again");
            }
            Move w = r.next(f::plan, f.now);
            assertFalse(w.stop(), "stopped with " + f.inv);
            if (w.rung() != null) continue;
            Step s = w.plan().first();
            String why = f.trouble.why(s, f);
            f.now += 30_000;
            if (why == null) { f.inv.merge("sand", ((Step.Gather) s).count(), Integer::sum); r.worked(s, f.inv, f::plan); }
            else { f.x += 100; assertFalse(r.failed(s, Failure.of(why, s), f.place(), f::plan, f.now).stop(), "gave up with " + f.inv); }
        }
        assertTrue(dead[0] && f.has("sand") >= 40, f.inv.toString());
    }

    @Test void onlyLeftDoesNotDependOnTheOrder() {
        for (var goal : List.of(m("glass", 2, "oak_door", 3), m("oak_door", 3, "glass", 2))) {
            Field f = new Field(FEW, goal);
            f.trouble = (s, w) -> sand(s) ? "Baritone found no sand/red_sand to mine" : null;
            f.run(Field.recovery(FEW), 100);
            assertEquals(Set.of("glass"), left(f));
            assertTrue(f.end.onlyLeft(), goal.toString());
        }
    }

    @Test void twoThingsThatCantBeHadDoNotTakeTurnsForEver() {
        Field f = new Field(FEW, m("sand", 2, "gravel", 2, "dirt", 2));
        f.trouble = (s, w) -> s instanceof Step.Gather g ? "Baritone found no " + g.label() + " to mine" : null;
        f.run(Field.recovery(FEW), 60);
        assertEquals(Set.of("sand", "gravel", "dirt"), left(f));
    }

    @Test void aStepThatWorkedEndsTheTroubleWithThePlaceAndTheTable() {
        Recovery r = Field.recovery(FEW);
        Field f = new Field(FEW, m("oak_door", 9));
        Step dig = f.plan(FEW.planner(), Set.of()).first();
        Step door = f.plan(FEW.planner(), Set.of()).steps().stream().filter(s -> s instanceof Step.Craft c && c.recipe().output().equals("oak_door")).findFirst().orElseThrow();
        Failure shut = Failure.of("could not walk out of the base", dig), far = Failure.of("could not walk to the crafting_table", door);
        for (Failure x : List.of(shut, far)) {
            Step s = x == shut ? dig : door;
            assertEquals(Rung.ELSEWHERE, r.failed(s, x, f.place(), f::plan, 1).rung());
            assertNotEquals(Rung.ELSEWHERE, r.failed(s, x, f.place(), f::plan, 1).rung());
        }
        f.inv.put("oak_log", 3);
        r.worked(dig, f.inv, f::plan);
        assertEquals(Rung.ELSEWHERE, r.failed(dig, shut, f.place(), f::plan, 1).rung());
        f.inv.put("oak_door", 3);
        r.worked(door, f.inv, f::plan);
        assertEquals(Rung.ELSEWHERE, r.failed(door, far, f.place(), f::plan, 1).rung());
    }

    @Test void aChestOnTopOfTheOtherIsAnotherChest() {
        Field f = new Field(FEW, m("oak_planks", 4));
        f.store.put("oak_planks", 4);
        Recovery r = Field.recovery(FEW);
        Step take = f.plan(FEW.planner(), Set.of()).first();
        Failure none = Failure.of("could not take anything out of storage", take);
        assertEquals(Rung.ELSEWHERE, r.failed(take, none, new Recovery.Place(5, 64, 5), f::plan, 1).rung());
        assertEquals(Rung.ELSEWHERE, r.failed(take, none, new Recovery.Place(5, 65, 5), f::plan, 1).rung());
        assertEquals(Rung.OTHER_WAY, r.failed(take, none, new Recovery.Place(5, 65, 5), f::plan, 1).rung());
    }

    @Test void whatStorageDoesNotGiveIsGathered() {
        Field f = new Field(FEW, m("oak_planks", 4));
        f.store.putAll(m("oak_planks", 4));
        f.trouble = (s, w) -> s instanceof Step.Take ? "storage no longer has what the plan takes" : null;
        assertNotNull(copy(f).threeStrikes(20));
        f.run(Field.recovery(FEW), 20);
        assertNull(f.end, f.log.toString());
        assertEquals(List.of(Rung.ELSEWHERE, Rung.OTHER_WAY), rungs(f), "the other chests first");
    }

    static Field copy(Field f) {
        Field g = new Field(f.book, f.goal);
        g.inv.putAll(f.inv);
        g.store.putAll(f.store);
        g.trouble = f.trouble;
        return g;
    }

    /** Random goals, random failures: always an end, no impossible step (Field throws), no rung twice for an item and place without progress. */
    static void random(Books b, int runs) {
        List<String> can = b.can(), raws = new ArrayList<>(b.sources().keySet());
        for (int seed = 0; seed < runs; seed++) {
            Random r = new Random(seed);
            Map<String, Integer> goal = new LinkedHashMap<>();
            for (int i = 1 + r.nextInt(5); i > 0; i--) goal.put(can.get(r.nextInt(can.size())), 1 + r.nextInt(12));
            Set<String> never = new HashSet<>();
            for (int i = r.nextInt(3); i > 0; i--) never.add(raws.get(r.nextInt(raws.size())));
            Field f = new Field(b, goal);
            f.trouble = Field.random(r, 1 + r.nextInt(8), never);
            try { f.run(Field.recovery(b), 5000); } catch (AssertionError e) { throw new AssertionError("seed " + seed + ", goal " + goal + ", never " + never + ": " + e.getMessage(), e); }
            if (f.end == null) assertTrue(f.hasAll() && f.atHome, "seed " + seed);
            else for (var e : goal.entrySet()) if (f.has(e.getKey()) < e.getValue()) assertTrue(left(f).contains(e.getKey()), "seed " + seed + ": " + e + " missing and not named");
        }
    }

    @Test void randomFailures() { random(FEW, 400); }

    @Test void randomFailuresWithTheGamesRecipes() {
        Books b = Books.game();
        assumeTrue(b != null, "MCB_VANILLA_DATA does not name the game's data folder");
        random(b, 100);
    }

    @Test void noRungTwiceForAnItemAndPlace() {
        // everything fails, always: whatever is asked, a rung comes once for an item and place
        String[] texts = {"Baritone found no x to mine", "could not walk out of the base", "the furnace did not open", "no room in the inventory for what was crafted", "what is this", "could not take anything out of storage", "can't lay out x"};
        Field f = new Field(FEW, m("glass", 2, "oak_door", 3, "torch", 4, "cobblestone", 9));
        Random rnd = new Random(1);
        for (int run = 0; run < 200; run++) {
            Recovery r = Field.recovery(FEW);
            Set<String> seen = new HashSet<>();
            for (int i = 0; ; i++) {
                assertTrue(i < 300, "no end");
                Move n = r.next(f::plan, 0);
                if (n.stop()) break;
                if (n.plan().steps().isEmpty()) break;
                Step s = n.plan().first();
                Failure why = Failure.of(texts[rnd.nextInt(texts.length)], s);
                int x = 100 * rnd.nextInt(2);
                Move w = r.failed(s, why, new Recovery.Place(x, 0, 0), f::plan, 0);
                if (w.stop()) break;
                assertTrue(seen.add(w.rung() + " " + (why.items().isEmpty() ? why.kind() : why.items()) + " " + x), "twice: " + w.rung() + " for " + s + " at " + x);
            }
        }
    }
}
