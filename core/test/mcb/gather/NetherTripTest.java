package mcb.gather;

import static mcb.gather.PlannerTest.m;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Plans that need something from the Nether: one trip, its kit before it, what is made of the haul after it. */
class NetherTripTest {
    static PortalKitTest.World world(Object... carried) {
        PortalKitTest.World w = new PortalKitTest.World(carried);
        w.p = PortalKitTest.planner(true);
        return w;
    }

    static final Map<String, Integer> BUILD = m("quartz_block", 16, "glowstone", 4, "nether_bricks", 8, "cobblestone", 100, "oak_planks", 20);

    @Test void notWithoutLeave() {
        Plan p = PortalKitTest.planner().plan(BUILD, m(), Set.of(), null);
        assertEquals(Set.of("quartz_block", "glowstone", "nether_bricks"), p.cannot().keySet());
        assertTrue(p.cannot().get("quartz_block").contains("nether"), p.cannot().toString());
        assertTrue(p.steps().stream().noneMatch(s -> s instanceof Step.Trip));
    }

    @Test void oneTripForEverything() {
        Plan p = PortalKitTest.planner(true).plan(BUILD, m(), Set.of(), null);
        assertTrue(p.cannot().isEmpty(), p.cannot().toString());
        List<Step> trips = p.steps().stream().filter(s -> s instanceof Step.Trip).toList();
        assertEquals(1, trips.size(), p.steps().toString());
        Step.Trip t = (Step.Trip) trips.get(0);
        assertEquals(m("quartz", 64, "glowstone_dust", 16, "netherrack", 32), t.items());
        assertTrue(t.build());
        int at = p.steps().indexOf(t);
        assertTrue(p.steps().subList(0, at).stream().anyMatch(s -> s instanceof Step.Obsidian o && o.count() == 10), p.steps().toString());
    }

    @Test void playsFromNothing() {
        PortalKitTest.World w = world();
        w.noFlint = 3;
        w.run(BUILD, 200);
        assertEquals(1, w.trips, String.join("\n", w.log));
    }

    /** Stations are left behind after every gather and trips bring little: it still ends, with no second portal. */
    @Test void playsWithShortTrips() {
        PortalKitTest.World w = world();
        w.tripMax = 20;
        w.run(BUILD, 300);
        assertEquals(4, w.trips, String.join("\n", w.log));
        assertEquals(1, w.log.stream().filter(s -> s.contains("portal first")).count());
    }

    /** With the kit carried nothing is gathered for it. */
    @Test void kitCarried() {
        PortalKitTest.World w = world("obsidian", 10, "flint_and_steel", 1, "cobblestone", 224, "iron_pickaxe", 2);
        Plan p = w.p.plan(m("quartz", 20), w.inv, Set.of(), null);
        assertEquals(1, p.steps().size(), p.steps().toString());
        assertTrue(p.first() instanceof Step.Trip);
        assertEquals(1, w.run(m("quartz", 20), 5));
    }

    /** The build's own obsidian, cobblestone and flint and steel are not used up by the portal. */
    @Test void buildKeepsItsOwn() {
        PortalKitTest.World w = world();
        w.run(m("obsidian", 4, "cobblestone", 30, "flint_and_steel", 1, "glowstone", 2), 200);
        assertEquals(1, w.trips);
    }

    /** What the overworld has is not fetched from there, and its wood joins no gather of any log. */
    @Test void overworldFirst() {
        Plan p = PortalKitTest.planner(true).plan(m("oak_planks", 8, "crafting_table", 1, "furnace", 1, "cobblestone", 64), m(), Set.of(), null);
        assertFalse(p.steps().stream().anyMatch(s -> s instanceof Step.Trip), p.steps().toString());
        for (Step s : p.steps()) if (s instanceof Step.Gather g) assertFalse(g.source().blocks().contains("crimson_stem"), g.toString());
    }

    @Test void netherWood() {
        PortalKitTest.World w = world();
        w.run(m("crimson_planks", 12), 200);
        assertEquals(1, w.trips);
        assertTrue(w.log.stream().anyMatch(s -> s.contains("crimson_stem=3")), String.join("\n", w.log));
    }
}
