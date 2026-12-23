package mcb.gather;

import static mcb.gather.PlannerTest.m;
import static mcb.gather.PlannerTest.n;
import static mcb.gather.PlannerTest.cat;
import static mcb.gather.PlannerTest.simulate;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Any wood where any wood will do: a step whose recipe slot takes any planks (crafting table, sticks, wooden tools,
 * furnace fuel) gathers any kind of log, while a build that asks for oak planks still gets oak logs. The recipe book
 * is shaped like vanilla's wood: the #planks slots list every kind (oak first, as the game's tag does), and each kind's
 * planks come from its own logs, wood and stripped logs.
 */
class WoodKindsTest {
    static final List<String> KINDS = List.of("oak", "spruce", "birch");
    static final List<String> PLANKS = KINDS.stream().map(k -> k + "_planks").toList();
    static final List<String> PICKAXES = List.of("wooden_pickaxe", "stone_pickaxe");
    static final List<String> LOGS = KINDS.stream().map(k -> k + "_log").toList();

    static Planner planner() {
        List<Recipe> r = new ArrayList<>();
        for (String k : KINDS) {
            r.add(Recipe.craft(k + "_planks", true, k + "_planks", 4, n(1, List.of(k + "_log", k + "_wood", "stripped_" + k + "_log", "stripped_" + k + "_wood"))));
            r.add(Recipe.craft(k + "_wood", true, k + "_wood", 3, n(4, List.of(k + "_log"))));
        }
        r.add(Recipe.craft("stick", true, "stick", 4, n(2, PLANKS)));
        r.add(Recipe.craft("crafting_table", true, "crafting_table", 1, n(4, PLANKS)));
        r.add(Recipe.craft("wooden_pickaxe", false, "wooden_pickaxe", 1, cat(n(3, PLANKS), n(2, List.of("stick")))));
        r.add(Recipe.craft("stone_pickaxe", false, "stone_pickaxe", 1, cat(n(3, List.of("cobblestone")), n(2, List.of("stick")))));
        r.add(Recipe.craft("furnace", false, "furnace", 1, n(8, List.of("cobblestone"))));
        r.add(Recipe.craft("oak_door", false, "oak_door", 3, n(6, List.of("oak_planks"))));
        r.add(Recipe.smelt("stone", "stone", List.of("cobblestone"), 200));
        r.add(Recipe.smelt("glass", "glass", List.of("sand"), 200));
        Map<String, List<String>> tools = new HashMap<>();
        tools.put("stone", PICKAXES);
        Map<String, Integer> fuel = new LinkedHashMap<>();
        for (String k : KINDS) { fuel.put(k + "_planks", 300); fuel.put(k + "_log", 300); }
        fuel.put("stick", 100); fuel.put("wooden_pickaxe", 200); fuel.put("crafting_table", 300);
        return new Planner(r, Sources.sources(tools), fuel);
    }

    static List<Step.Gather> gathers(Plan p) {
        List<Step.Gather> out = new ArrayList<>();
        for (Step s : p.steps()) if (s instanceof Step.Gather g) out.add(g);
        return out;
    }

    @Test void toolsAndTableTakeAnyLogWhenNoneIsInSight() {
        // a desert or snowy plains: no wood seen, every kind costs the same (the old plan hunted oak_log: first in the tag)
        Plan plan = planner().plan(m("cobblestone", 4), m(), Set.of(), Set.of("stone", "sand"));
        Step.Gather g = assertInstanceOf(Step.Gather.class, plan.first(), plan.steps().toString());
        assertEquals("gather 3 any_log", g.toString());
        assertTrue(g.anyKind());
        assertEquals(Set.copyOf(LOGS), Set.copyOf(g.anyOf()));
        assertEquals(Set.copyOf(LOGS), Set.copyOf(g.source().blocks()), "the executor mines any of them");
        assertTrue(g.source().tools().isEmpty());
    }

    @Test void onlySpruceInTheWorld() {
        // the whole ladder of tools, stations and fuel in a world whose only trees are spruce
        Set<String> world = Set.of("spruce_log", "cobblestone", "sand", "dirt");
        int r = simulate(planner(), m("cobblestone", 10, "stone", 2, "glass", 2), new HashMap<>(), new HashMap<>(), null, world);
        assertTrue(r <= 25, "rounds " + r);
        r = simulate(planner(), m("cobblestone", 4), new HashMap<>(), new HashMap<>(), Set.of("sand"), Set.of("birch_log", "cobblestone"));
        assertTrue(r <= 12, "rounds " + r);
    }

    @Test void seenKindComesFirst() {
        Plan plan = planner().plan(m("cobblestone", 4), m(), Set.of(), Set.of("spruce_log"));
        Step.Gather g = assertInstanceOf(Step.Gather.class, plan.first());
        assertEquals("spruce_log", g.item());
        assertEquals("spruce_log", g.anyOf().get(0));
        assertTrue(g.anyKind(), "the others still do");
        assertTrue(plan.steps().stream().anyMatch(s -> s.toString().equals("craft spruce_planks x1 (4)")), plan.steps().toString());
    }

    @Test void buildsOakPlanksStillGetOakLogs() {
        // the schematic asks for oak planks: those come from oak logs only
        Plan plan = planner().plan(m("oak_planks", 8), m(), Set.of(), Set.of("spruce_log"));
        List<Step.Gather> gs = gathers(plan);
        assertEquals(1, gs.size(), plan.steps().toString());
        assertEquals("gather 2 oak_log", gs.get(0).toString());
        assertFalse(gs.get(0).anyKind());
        assertEquals(List.of("oak_log"), gs.get(0).source().blocks());
        // and in a world without oak it can't be done by gathering spruce
        try {
            simulate(planner(), m("oak_planks", 8), new HashMap<>(), new HashMap<>(), null, Set.of("spruce_log"));
            throw new IllegalStateException("should not finish");
        } catch (AssertionError e) {
            assertTrue(e.getMessage().contains("hunts gather 2 oak_log"), e.getMessage());
        }
    }

    @Test void oakDoorIsOakButItsTableIsAnyWood() {
        Plan plan = planner().plan(m("oak_door", 1), m(), Set.of(), null);
        List<Step.Gather> gs = gathers(plan);
        assertEquals(2, gs.size(), plan.steps().toString());
        Step.Gather any = gs.stream().filter(Step.Gather::anyKind).findFirst().orElseThrow();
        Step.Gather oak = gs.stream().filter(g -> !g.anyKind()).findFirst().orElseThrow();
        assertEquals(1, any.count(), "4 planks for the table");
        assertEquals("gather 2 oak_log", oak.toString(), "6 oak planks for the door");
        // a world with oak and spruce: done; a world with only spruce: the door is the rig, it fails on oak only
        assertTrue(simulate(planner(), m("oak_door", 1), new HashMap<>(), new HashMap<>(), null, Set.of("spruce_log", "oak_log")) <= 10);
    }

    @Test void kindAlreadyCarriedWinsATie() {
        // one spruce log carried (4 planks), the sticks want 8: the rest is spruce first, not oak by list order
        Plan plan = planner().plan(m("stick", 16), m("spruce_log", 1), Set.of(), Set.of());
        Step.Gather g = assertInstanceOf(Step.Gather.class, plan.first(), plan.steps().toString());
        assertEquals(1, g.count());
        assertEquals("spruce_log", g.item(), plan.steps().toString());
        assertTrue(g.anyKind());
    }

    @Test void mixedPlanksMakeATable() {
        // vanilla's #planks recipes take mixed kinds: 2 oak + 2 birch planks are a crafting table, nothing to gather
        Plan plan = planner().plan(m("crafting_table", 1), m("oak_planks", 2, "birch_planks", 2), Set.of(), null);
        assertEquals(List.of("craft crafting_table x1 (1)"), plan.steps().stream().map(Object::toString).toList());
        Plan pick = planner().plan(m("wooden_pickaxe", 1), m("oak_planks", 1, "spruce_planks", 1, "birch_planks", 1, "stick", 2), Set.of(Planner.TABLE), null);
        assertEquals(List.of("craft wooden_pickaxe x1 (1)"), pick.steps().stream().map(Object::toString).toList());
    }

    @Test void fuelIsAnyPlanks() {
        // smelting stone with a furnace and the cobblestone carried: the fuel's planks may come from any log
        Plan plan = planner().plan(m("stone", 2), m("cobblestone", 2, "furnace", 1), Set.of(), Set.of());
        Step.Gather g = assertInstanceOf(Step.Gather.class, plan.first(), plan.steps().toString());
        assertTrue(g.anyKind(), plan.steps().toString());
        Step.Smelt sm = (Step.Smelt) plan.steps().get(plan.steps().size() - 1);
        assertTrue(sm.fuel().endsWith("_planks"), sm.toString());
        // carried planks of a kind are burnt as they are
        Plan carried = planner().plan(m("stone", 2), m("cobblestone", 2, "furnace", 1, "birch_planks", 2), Set.of(), Set.of());
        assertEquals("smelt 2 stone (fuel 2 birch_planks)", carried.first().toString());
    }

    @Test void chainsAreFound() {
        Planner p = planner();
        p.cost("oak_planks");
        Planner.Chain c = p.chain("spruce_planks");
        assertEquals("spruce_log", c.raw());
        assertEquals(0.25, c.per(), 1e-9);
        assertTrue(c.items().containsAll(List.of("spruce_planks", "spruce_log", "stripped_spruce_log")));
        assertEquals(null, p.chain("wooden_pickaxe"), "two ingredients: no chain");
        assertEquals(null, p.chain("stone"), "a furnace: no chain");
        // wood (4 logs -> 3) is not at the planks' rate
        assertEquals(4.0 / 3, p.chain("oak_wood").per(), 1e-9);
        HashSet<String> raws = new HashSet<>(p.anyKind(PLANKS, "oak_planks").raws());
        assertEquals(Set.copyOf(LOGS), raws);
        assertEquals(null, p.anyKind(List.of("oak_planks"), "oak_planks"), "one kind only: strict");
    }
}
