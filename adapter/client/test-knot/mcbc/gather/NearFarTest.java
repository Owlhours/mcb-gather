package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcb.gather.Plan;
import mcb.gather.Step;
import mcbc.TestPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

/** A site with its own chests, one base container near it and others far away: every load ends, and nothing goes round in circles. */
class NearFarTest {
    static int depots(Storage st, Item i) { int n = 0; for (Storage.Box b : st.boxes) if (b.depot) n += b.count(i); return n; }

    /** The real loop (GatherRun.tick) until nothing is to be taken any more, the run ended, or 60 rounds. */
    static String loop(Site s, GatherRun r, Storage st, Item it) {
        TestPlayer.onGoal = g -> { if (g instanceof baritone.api.pathing.goals.GoalGetToBlock b) TestPlayer.stand(s.mc.player, b.getGoalPos().offset(-1, 0, 0)); };
        GatherRun.current = r;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 20000 && GatherRun.current == r && r.rounds < 60; i++) {
            if (Site.get(r, "action") == null) {
                Plan p = r.plan(s.mc);
                sb.append("round ").append(r.rounds).append(": carried ").append(Site.carried(s.mc, it)).append(" site ").append(depots(st, it)).append(" take ").append(p.take()).append('\n');
                if (p.done() || !(p.first() instanceof Step.Take)) { GatherRun.current = null; break; }
            }
            GatherRun.tick(s.mc);
        }
        GatherRun.current = null;
        return sb + "end " + r.endText + "\n" + String.join("\n", r.log.subList(Math.max(0, r.log.size() - 25), r.log.size()));
    }

    /** 2900 of the build's 3000 planks 60 blocks away, 100 in a chest beside the site. */
    @Test
    void aBaseChestNearTheSiteAndOneFarAway() {
        Site s = new Site();
        s.mc.player.getInventory().setItem(0, new ItemStack(Items.STICK));
        Storage st = new Storage(s.at(30, 0, 0), 48);
        Site.chest(s.at(60, 0, 0), Items.OAK_PLANKS, 1450); Site.chest(s.at(60, 0, 3), Items.OAK_PLANKS, 1450);
        Site.known(st, s.at(60, 0, 0), Items.OAK_PLANKS, 1450); Site.known(st, s.at(60, 0, 3), Items.OAK_PLANKS, 1450);
        Site.chest(s.at(-4, 0, 0), Items.OAK_PLANKS, 100); Site.known(st, s.at(-4, 0, 0), Items.OAK_PLANKS, 100);
        for (int z : new int[] {0, 3}) { Site.chest(s.at(2, 0, z)); Storage.Box d = Site.known(st, s.at(2, 0, z)); d.depot = d.supply = true; }
        GatherRun r = s.run(st, Map.of("oak_planks", 3000));
        String log = loop(s, r, st, Items.OAK_PLANKS);
        assertNull(r.endText, log);
        assertTrue(r.plan(s.mc).done(), log);
        assertEquals(2900, depots(st, Items.OAK_PLANKS), log);
    }
}
