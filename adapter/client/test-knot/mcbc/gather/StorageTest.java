package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcb.schem.Schem;
import mcbc.Driver;
import mcbc.SupplyStock;
import mcbc.TestPlayer;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

/** What a run knows of the containers, from one /mcbc gather to the next. */
class StorageTest {
    private static final Schem ONE = new Schem(1, 1, 1, new char[] {0});

    /** Runs the survey until it ends (Baritone puts the player beside each chest) or {@code ticks} are over. */
    private static void survey(Site s, int ticks) {
        TestPlayer.onGoal = g -> { if (g instanceof baritone.api.pathing.goals.GoalGetToBlock b) TestPlayer.stand(s.mc.player, b.getGoalPos().offset(-1, 0, 0)); };
        assertNull(GatherRun.survey(s.mc, "test", ONE, s.at(6, 0, 6), 24, st -> { }));
        for (int i = 0; i < ticks && GatherRun.current != null; i++) GatherRun.tick(s.mc);
    }

    @Test
    void aFinishedSurveyIsUsedAgain() {
        Site s = new Site();
        Site.chest(s.at(5, 0, 0), Items.OAK_PLANKS, 10);
        Site.chest(s.at(10, 0, 0), Items.STICK, 3);
        survey(s, 200);
        assertNull(GatherRun.current, "still surveying");
        Storage st = Storage.recent(s.home, 24);
        assertNotNull(st, GatherRun.last.endText);
        assertEquals(2, st.readCount());
    }

    /** A key press ends the survey after the first of two chests: the next /mcbc gather looks again. */
    @Test
    void aSurveyThatWasStoppedIsNotUsed() {
        Site s = new Site();
        Site.chest(s.at(5, 0, 0), Items.OAK_PLANKS, 10);
        Site.chest(s.at(10, 0, 0), Items.STICK, 3);
        survey(s, 12);
        assertNotNull(GatherRun.current);
        assertEquals(1, GatherRun.current.storage().readCount());
        GatherRun.current.stop(s.mc, "you pressed forward");
        assertNull(Storage.recent(s.home, 24), "a survey that looked into 1 of 2 chests is offered as the base's storage");
    }

    /** Another world within five minutes, the player at the same coordinates. */
    @Test
    void theSurveyOfAnotherWorldIsNotUsed() {
        Site s = new Site();
        Site.chest(s.at(5, 0, 0), Items.OAK_PLANKS, 10);
        survey(s, 200);
        assertNotNull(Storage.recent(s.home, 24));
        TestPlayer.install(s.home);   // (a new client level: another world joined)
        assertNull(Storage.recent(s.home, 24), "chests of the world left are offered as this world's storage");
    }

    /** A supply container beyond the survey, taken off the list between two /mcbc gather: the build does not fetch from it. */
    @Test
    void aContainerTakenOffTheSupplyListNoLongerCountsAsOne() {
        Site s = new Site();
        Storage st = new Storage(s.home, 24);
        Site.chest(s.at(5, 0, 0), Items.OAK_PLANKS, 10);
        Storage.Box b = Site.known(st, s.at(5, 0, 0), Items.OAK_PLANKS, 10);
        Driver.supplies.add(s.at(5, 0, 0));
        GatherRun.addSupplies(s.mc, st);
        assertTrue(b.supply);
        assertTrue(Site.notInSupplies(st, "oak_planks", 10).isEmpty());
        Driver.supplies.clear();   // (/mcbc supply clear)
        GatherRun.addSupplies(s.mc, st);
        assertEquals(Map.of("oak_planks", 10), Site.notInSupplies(st, "oak_planks", 10), "the build is started without the container, so its planks have to be carried");
    }

    /** A supply container outside the base: not known at the plan, read by the time the same command is confirmed. */
    @Test
    void aSupplyContainerReadSinceThePlanCounts() {
        Site s = new Site();
        Site.chest(s.at(60, 0, 0), Items.OAK_PLANKS, 10);
        Storage st = new Storage(s.home, 24);
        Driver.supplies.add(s.at(60, 0, 0));
        GatherRun.addSupplies(s.mc, st);   // (the plan)
        assertEquals("a supply container not looked into yet", st.box(s.at(60, 0, 0)).skipped);
        TestPlayer.seen(s.at(60, 0, 0), Map.of(Items.OAK_PLANKS, 10), System.currentTimeMillis());   // (SupplyStock's read from the server came back)
        assertEquals(Map.of(Items.OAK_PLANKS, 10), SupplyStock.seenAt(s.at(60, 0, 0)));
        GatherRun.addSupplies(s.mc, st);   // (the confirm)
        assertNull(st.box(s.at(60, 0, 0)).skipped);
        assertTrue(Site.notInSupplies(st, "oak_planks", 10).isEmpty(), "the run gathers 10 oak_planks the build fetches from the supply container");
    }

    /** A supply container the last build emptied: a second /mcbc gather within five minutes does not count on it. */
    @Test
    void aSupplyContainerTheBuildEmptiedDoesNotCount() {
        Site s = new Site();
        Site.chest(s.at(5, 0, 0), Items.OAK_PLANKS, 10);
        survey(s, 200);
        Storage st = Storage.last();
        Driver.supplies.add(s.at(5, 0, 0));
        GatherRun.addSupplies(s.mc, st);
        assertTrue(Site.notInSupplies(st, "oak_planks", 10).isEmpty());
        TestPlayer.seen(s.at(5, 0, 0), Map.of(), System.currentTimeMillis() + 1000);   // (the builder took the planks: what SupplyStock saw then)
        GatherRun.addSupplies(s.mc, st);
        assertEquals(Map.of("oak_planks", 10), Site.notInSupplies(st, "oak_planks", 10), "the 10 planks the last build took out are still counted");
    }
}
