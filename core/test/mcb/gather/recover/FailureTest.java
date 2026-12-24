package mcb.gather.recover;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import mcb.gather.Books;
import mcb.gather.Step;
import mcb.gather.recover.Failure.Kind;
import org.junit.jupiter.api.Test;

/** Every text a gather run fails with has a kind, a plain sentence and an advice, and keeps its wording. */
class FailureTest {
    /** GatherRun's texts, as they come out. */
    static final List<String> TEXTS = List.of("Baritone found no sand/red_sand to mine", "no any_log gathered in 3 minutes", "could not walk out of the base", "Baritone keeps going for the base's own blocks",
        "could not walk to the crafting_table at 12, 64, -7 (a new one next time)", "could not walk to the furnace", "no room to put down a furnace", "could not place the crafting_table (tried 4 spots)",
        "no crafting_table carried", "no chest carried", "the furnace did not open", "the furnace closed", "the crafting table closed", "unknown recipe minecraft:x", "can't lay out minecraft:x",
        "the game gives nothing for this craft", "short of the ingredients for oak_door", "ran out of an ingredient while filling the grid", "could not fill the grid", "ran out of an item while loading the furnace",
        "could not load the furnace", "the furnace ran out of fuel", "the furnace stopped smelting", "no room in the inventory for what was crafted", "storage no longer has what the plan takes",
        "could not take anything out of storage", "no room for a chest by the build site", "could not put a chest down at the build site", "could not walk to the build site", "can't get to it (walked 90 s)",
        "no free hand to open it with", "it is gone", "it does not open (a block on top of it?)", "it does not open", "could not walk back to where it started (14 blocks away, y 70 vs 64)",
        "gathered everything, but the build did not start: not here", "has everything it can get, but can't get 3 white_wool (needs mobs)", "the player died",
        "lava or fire next to the bot six times in 10 minutes: stopping before it dies", "lava or fire next to the bot six times at 1, 2, 3 in 10 minutes: stopping before it dies", "you pressed forward",
        "a screen was opened (ChatScreen)", "left the world", "gathering needs Baritone (it does the walking and digging); it isn't installed", "switch to survival first", "can't get to it without digging", "gathering reads the recipes from the game's own server, so it works in singleplayer worlds only for now");

    @Test void everyTextHasAKindAndAnAdvice() {
        for (String t : TEXTS) {
            Failure f = Failure.of(t, null);
            assertNotEquals(Kind.UNKNOWN, f.kind(), t);
            assertEquals(t, f.text());
            for (String s : List.of(f.what(), f.advice())) assertTrue(s.endsWith(".") && !s.contains("$") && !s.replace("limited_crafting", "").contains("_"), t + ": " + s);
        }
        for (Failure.Rule r : Failure.TABLE) assertTrue(TEXTS.stream().anyMatch(t -> r.text().matcher(t).matches()), "no example for " + r.text());
        for (Kind k : Kind.values()) {
            List<Recovery.Rung> o = Recovery.ORDER.get(k);
            assertEquals(Recovery.Rung.STOP, o.get(o.size() - 1), k + "");
            assertEquals(o.size(), Set.copyOf(o).size(), k + "");
        }
    }

    @Test void anUnknownTextIsNamedAsItIs() {
        Failure f = Failure.of("internal error: java.lang.ArrayIndexOutOfBoundsException: 5", null);
        assertEquals(Kind.UNKNOWN, f.kind());
        assertTrue(f.what().contains("ArrayIndexOutOfBounds"));
        assertFalse(f.advice().isEmpty());
    }

    @Test void itIsAboutTheStepsItems() {
        Books b = Books.few();
        Step log = b.planner().plan(Map.of("crafting_table", 1), Map.of(), Set.of(), null).first();
        assertTrue(Failure.of("no any_log gathered in 3 minutes", log).items().containsAll(Set.of("oak_log", "birch_log")));
        assertEquals("It looked for any log for minutes and got none.", Failure.of("no any_log gathered in 3 minutes", log).what());
        assertEquals("It found no log it may dig near here.", Failure.of("Baritone found no any_log to mine", log).what());
        Step dirt = b.planner().plan(Map.of("dirt", 1), Map.of(), Set.of(), null).first();
        assertEquals("It found no grass block it may dig near here.", Failure.of("Baritone found no grass_block to mine", dirt).what());
        assertTrue(Failure.of("Baritone found no grass_block to mine", dirt).advice().startsWith("Bring dirt yourself"), "not the grass block");
        assertEquals(Set.of(), Failure.of("could not walk out of the base", log).items());
        assertEquals(Set.of("furnace"), Failure.of("could not walk to the furnace", log).items());
    }
}
