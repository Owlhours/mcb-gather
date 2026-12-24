package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcb.gather.Plan;
import mcbc.TestPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

/** The chest the run puts down at the build site for its loads. */
class DepotTest {
    /** The chests for the site have to be carried there: those in a supply container do not count as had. */
    @Test
    void chestsInASupplyContainerAreFetchedForTheSite() {
        Site s = new Site();
        Storage st = new Storage(s.at(60, 0, 0), 24);
        Site.known(st, s.at(60, 0, 0), Items.OAK_PLANKS, 40 * 64);
        Site.known(st, s.at(60, 0, 3), Items.CHEST, 8).supply = true;
        GatherRun r = s.run(st, Map.of("oak_planks", 40 * 64));
        Object a = Site.call(r, "haul", s.mc, r.plan(s.mc));
        assertEquals(null, a);
        assertNotNull(Site.get(r, "depotGoal"));
        Plan p = r.plan(s.mc);
        assertFalse(p.done(), "nothing left to do, with no chest carried: the run goes to the site to put one down");
        assertEquals(Map.of("chest", 2), p.take());
    }

    /** The builder refuses a supply container more than a block under the build's bottom: no chest is put there. */
    @Test
    void noChestWhereTheBuilderWouldRefuseIt() {
        Site s = new Site();
        // a dip 2 below the build's floor beside home (0 0 0; the box is at 6 0 6), the floor itself in reach
        for (int x = -5; x <= 2; x++) for (int z = -5; z <= 5; z++) { Site.put(s.at(x, -3, z), Blocks.STONE); Site.put(s.at(x, -2, z), Blocks.AIR); Site.put(s.at(x, -1, z), Blocks.AIR); }
        TestPlayer.stand(s.mc.player, s.at(1, -2, 1));
        assertTrue(s.mc.player.blockPosition().distSqr(s.home) <= 9);
        GatherRun r = s.run(new Storage(s.at(60, 0, 0), 24), Map.of());
        BlockPos c = r.placeSpot(s.mc, true);
        assertNotNull(c);
        assertEquals(null, mcbc.Layouts.problem(s.mc, r.schem, r.origin, c));
    }
}
