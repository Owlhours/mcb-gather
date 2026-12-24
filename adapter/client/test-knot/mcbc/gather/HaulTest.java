package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;
import mcb.gather.Plan;
import mcbc.TestPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

/** Taking from storage: into the inventory, or in loads to the chest at the build site. */
class HaulTest {
    private static int in(Container c, Item it) {
        int n = 0;
        for (int i = 0; i < c.getContainerSize(); i++) if (c.getItem(i).is(it)) n += c.getItem(i).getCount();
        return n;
    }

    private static String drive(Site s, Object action, int ticks) {
        for (int i = 0; i < ticks; i++) {
            String r = (String) Site.call(action, "tick", s.mc);
            if (r != null) return r;
        }
        return null;
    }

    @Test
    void takesExactlyWhatIsWanted() {
        Site s = new Site();
        Container c = Site.chest(s.at(2, 0, 0), Items.OAK_PLANKS, 200);
        Storage st = new Storage(s.home, 24);
        Site.known(st, s.at(2, 0, 0), Items.OAK_PLANKS, 200);
        GatherRun r = s.run(st, Map.of("oak_planks", 100));
        Object a = Site.call(r, "haul", s.mc, r.plan(s.mc));
        assertEquals("ok", drive(s, a, 100));
        assertEquals(100, Site.carried(s.mc, Items.OAK_PLANKS));
        assertEquals(100, in(c, Items.OAK_PLANKS));
        assertEquals(100, st.boxes.get(0).count(Items.OAK_PLANKS));
    }

    /** The planks are for crafting (the goal is stairs, and a table to make them on): once at the site they are not fetched again. */
    @Test
    void whatTheStepsNeedIsNotCarriedToTheSiteTwice() {
        Site s = new Site();
        Storage st = new Storage(s.at(60, 0, 0), 24);
        Site.known(st, s.at(60, 0, 0), Items.OAK_PLANKS, 1000);
        Storage.Box depot = Site.known(st, s.at(2, 0, 0), Items.OAK_PLANKS, 80);
        depot.depot = depot.supply = true;
        GatherRun r = s.run(st, Map.of("oak_stairs", 40));
        Plan plan = r.plan(s.mc);
        assertEquals(Map.of("oak_planks", 64), plan.take());
        Object a = Site.call(r, "haul", s.mc, plan);
        assertNull(Site.get(a, "depots"), "another load to the site's chest, which holds the 64 planks already: " + a);
        assertEquals(64, ((Map<?, ?>) Site.get(a, "want")).get(Items.OAK_PLANKS));
    }

    /** A load that fills the inventory with blocks: the site's chest can still be opened. */
    @Test
    void aFullLoadCanBePutDown() {
        Site s = new Site();
        Container base = Site.chest(s.at(60, 0, 0), Items.OAK_PLANKS, 27 * 64), base2 = Site.chest(s.at(60, 0, 3), Items.OAK_PLANKS, 27 * 64);
        Container site = Site.chest(s.at(2, 0, 0)), site2 = Site.chest(s.at(2, 0, 3));
        Storage st = new Storage(s.at(60, 0, 0), 24);
        Site.known(st, s.at(60, 0, 0), Items.OAK_PLANKS, 27 * 64);
        Site.known(st, s.at(60, 0, 3), Items.OAK_PLANKS, 27 * 64);
        Storage.Box d1 = Site.known(st, s.at(2, 0, 0)), d2 = Site.known(st, s.at(2, 0, 3));
        d1.depot = d1.supply = d2.depot = d2.supply = true;
        TestPlayer.onGoal = g -> { var p = ((baritone.api.pathing.goals.GoalGetToBlock) g).getGoalPos(); TestPlayer.stand(s.mc.player, p.offset(-1, 0, 0)); };
        GatherRun r = s.run(st, Map.of("oak_planks", 40 * 64));
        Object a = Site.call(r, "haul", s.mc, r.plan(s.mc));
        String end = drive(s, a, 400);
        assertNull(d1.skipped, String.join("\n", r.log));
        assertEquals("ok", end, String.join("\n", r.log));
        assertEquals(0, Site.carried(s.mc, Items.OAK_PLANKS), String.join("\n", r.log));
    }

    /** The chest an earlier run put down at another build site is not where this run leaves its loads. */
    @Test
    void theChestOfAnotherSiteIsNotUsed() {
        Site s = new Site();
        Storage st = new Storage(s.at(60, 0, 0), 24);
        Site.known(st, s.at(60, 0, 0), Items.OAK_PLANKS, 40 * 64);
        Storage.Box old = Site.known(st, s.at(80, 0, 0));
        old.depot = old.supply = true;
        GatherRun r = s.run(st, Map.of("oak_planks", 40 * 64));
        Object a = Site.call(r, "haul", s.mc, r.plan(s.mc));
        assertNull(a, "a load goes to the chest 80 blocks from this build: " + a);
        assertEquals(Map.of("chest", 2), Site.get(r, "depotGoal"));
    }
}
