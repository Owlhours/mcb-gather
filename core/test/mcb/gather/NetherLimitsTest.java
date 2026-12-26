package mcb.gather;

import mcb.game.GameClock;
import static mcb.gather.PlannerTest.cat;
import static mcb.gather.PlannerTest.m;
import static mcb.gather.PlannerTest.n;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** How far, how long and how close to lava a gather in the Nether goes, and what it plans there. */
class NetherLimitsTest {
    long now = 5_000_000;
    final NetherLimits l = new NetherLimits(new GameClock(() -> now), new Cell(100, 70, -50));

    /** All well, at this place. */
    String at(double x, double y, double z) { return l.home(x, y, z, 80, 500, 64, false); }

    @Test void nothingWrongStays() {
        assertNull(l.home(110, 70, -50, NetherLimits.BLOCKS, 1, 1, false));
    }

    @Test void theLeash() {
        assertNull(at(164, 70, -50));
        assertTrue(at(164.2, 70, -50).contains("64 blocks from the portal"));
        assertTrue(at(140, 120, -30).contains("from the portal"), "up counts too");
        assertFalse(l.leaveOut(156, 70, -50));
        assertTrue(l.leaveOut(157, 70, -50));
    }

    @Test void theLavaSea() {
        assertFalse(l.leaveOut(100, 40, -50));
        assertTrue(l.leaveOut(100, 39, -50));
        NetherLimits low = new NetherLimits(new GameClock(() -> now), new Cell(0, 34, 0));   // (a portal in a cave under 40: its own floor)
        assertFalse(low.leaveOut(5, 33, 0));
        assertTrue(low.leaveOut(5, 32, 0));
    }

    /** Magma block and soul sand lie between the lava sea and 40: a trip after them digs down to 33, any other stays at 40. */
    @Test void goodsThatLieLow() {
        NetherLimits magma = new NetherLimits(new GameClock(() -> now), new Cell(100, 70, -50)).after(java.util.List.of("quartz", "magma_block"));
        assertFalse(magma.leaveOut(100, 33, -50));
        assertTrue(magma.leaveOut(100, 32, -50));
        assertTrue(new NetherLimits(new GameClock(() -> now), new Cell(100, 70, -50)).after(java.util.List.of("quartz")).leaveOut(100, 39, -50));
    }

    @Test void tenMinutes() {
        now += 599_999;
        assertNull(at(100, 70, -50));
        now += 1;
        assertTrue(at(100, 70, -50).contains("10 minutes"));
    }

    @Test void whatRunsOut() {
        assertTrue(l.home(100, 70, -50, 47, 500, 64, false).contains("47 blast-proof"));
        assertTrue(l.home(100, 70, -50, 80, 0, 64, false).contains("pickaxe"));
        assertTrue(l.home(100, 70, -50, 80, 500, 0, false).contains("inventory"));
    }

    @Test void aFortress() { assertTrue(l.home(100, 70, -50, 80, 500, 64, true).contains("fortress")); }

    @Test void theThirdFlightIsTheLast() {
        l.fled(120, 70, -50);
        l.fled(100, 70, -20);
        assertNull(at(100, 70, -50));
        l.fled(100, 90, -50);
        assertTrue(at(100, 70, -50).contains("3 times"));
    }

    @Test void lavaItFledFromIsRemembered() {
        assertFalse(l.leaveOut(125, 70, -50));
        l.fled(130, 70, -50);
        l.fled(100, 70, -20);   // (the first is not forgotten for the second)
        assertTrue(l.leaveOut(118, 70, -50));
        assertFalse(l.leaveOut(117, 70, -50));
        assertTrue(l.leaveOut(100, 70, -30));
    }

    @Test void placesToLookFromAreInsideTheLeash() {
        Set<Cell> seen = new HashSet<>();
        for (Cell c; (c = l.nextSpot()) != null; ) { assertFalse(l.leaveOut(c.x(), c.y(), c.z()), c.toString()); assertTrue(seen.add(c)); }
        assertEquals(6, seen.size());
    }

    @Test void whatItRefuses() {
        for (Sources.Natural s : Sources.NETHER) assertNull(NetherLimits.refusal(s.drops()));
        assertTrue(NetherLimits.refusal("nether_quartz_ore").contains("drops quartz"));
        assertTrue(NetherLimits.refusal("glowstone").contains("drops glowstone_dust"));
        assertTrue(NetherLimits.refusal("blaze_rod").contains("mobs"));
        assertTrue(NetherLimits.refusal("oak_log").contains("overworld has it"));
        for (String i : List.of("ancient_debris", "nether_wart", "nether_bricks", "end_stone", "nonsense")) assertNotNull(NetherLimits.refusal(i), i);
    }

    @Test void pickaxes() {
        assertEquals(0, NetherLimits.uses(19, 131));
        assertEquals(111, NetherLimits.uses(131, 131));
        assertEquals(0, NetherLimits.uses(0, 0));
        assertEquals(120 + 64, NetherLimits.usesNeeded("quartz", 64));
        assertEquals(120 + 22, NetherLimits.usesNeeded("glowstone_dust", 64));
    }

    // ---- the plan out there: only the Nether's blocks, and what is carried

    static final List<String> PICKAXES = List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe", "diamond_pickaxe");

    static Map<String, List<String>> tools() {
        Map<String, List<String>> t = new HashMap<>();
        for (String b : List.of("netherrack", "nether_quartz_ore", "basalt", "blackstone", "magma_block")) t.put(b, PICKAXES);
        return t;
    }

    static void oneGatherEach(Planner p) {
        for (Sources.Natural s : Sources.NETHER) {
            Plan plan = p.plan(m(s.drops(), 64), m("stone_pickaxe", 1, "cobblestone", 80, "dirt", 20), Set.of(), Set.of());
            assertTrue(plan.cannot().isEmpty(), plan.cannot().toString());
            assertEquals(1, plan.steps().size(), plan.steps().toString());
            assertTrue(plan.first() instanceof Step.Gather g && g.item().equals(s.drops()) && g.count() == 64 && g.source().blocks().equals(List.of(s.block())), plan.steps().toString());
        }
    }

    @Test void oneGatherAndNothingElse() {
        List<String> planks = List.of("oak_planks", "crimson_planks");
        Planner p = new Planner(List.of(Recipe.craft("crimson_planks", true, "crimson_planks", 4, n(1, List.of("crimson_stem"))), Recipe.craft("stick", true, "stick", 4, n(2, planks)),
            Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, planks)), Recipe.craft("wooden_pickaxe", false, "wooden_pickaxe", 1, cat(n(3, planks), n(2, List.of("stick")))),
            Recipe.smelt("quartz", "quartz", List.of("nether_quartz_ore"), 200)), Sources.nether(tools()), Map.of("oak_planks", 300));
        oneGatherEach(p);
        assertTrue(p.plan(m("dirt", 5), m("stone_pickaxe", 1), Set.of(), null).cannot().containsKey("dirt"), "nothing of the overworld's is planned");
    }

    @Test void withTheGamesOwnRecipes() {
        VanillaBook b = VanillaBook.load();
        assumeTrue(b != null, "MCB_VANILLA_DATA does not name the game's data folder");
        oneGatherEach(new Planner(b.recipes, Sources.nether(tools()), b.fuel));
    }
}
