package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

/** Chests at the site for more than one load (-Dmcbc.depotMore, -Dmcbc.depotGather; both on by default). */
class DepotMoreTest {
    /** The containers that hold build blocks are handed to the builder; the rest stay as they were. */
    @Test
    void whatTheSiteCannotHoldTheBuilderFetches() {
        Site s = new Site();
        Storage st = new Storage(s.at(60, 0, 0), 24);
        var cake = Site.known(st, s.at(60, 0, 0), Items.CAKE, 40);
        var other = Site.known(st, s.at(60, 0, 3), Items.STICK, 8);
        GatherRun r = s.run(st, Map.of("cake", 40));
        mcbc.Driver.supplies.clear();
        try {
            assertTrue((Boolean) Site.call(r, "handRest", Map.of(Items.CAKE, 40)));
            assertTrue(cake.supply && mcbc.Driver.supplies.contains(cake.pos));
            assertFalse(other.supply || mcbc.Driver.supplies.contains(other.pos));
            assertFalse((Boolean) Site.call(r, "handRest", Map.of(Items.CAKE, 40)), "nothing left to hand over");
        } finally { mcbc.Driver.supplies.clear(); }
    }

    /** (depotGather) What goes to the chest: the build's blocks; the temporary ones (and a few spare) stay, so do things the build does not ask for. */
    @Test
    void theBuildsOwnBlocksGoToTheChest() throws Exception {
        Site s = new Site();
        GatherRun r = s.run(new Storage(s.at(60, 0, 0), 24), Map.of("cobblestone", 200, "dirt", 10));
        var f = GatherRun.class.getDeclaredField("planned");
        f.setAccessible(true);
        f.set(r, Map.of("cobblestone", 200, "dirt", 42));
        var inv = s.mc.player.getInventory();
        inv.clearContent();
        inv.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        inv.setItem(9, new ItemStack(Items.COBBLESTONE, 64));
        inv.setItem(10, new ItemStack(Items.DIRT, 64));
        inv.setItem(11, new ItemStack(Items.ANDESITE, 64));
        assertEquals(Map.of(Items.COBBLESTONE, 128, Items.DIRT, 24), Site.call(r, "toDeposit", s.mc));
    }

    /** A few blocks of five kinds are no load, and what is in the bag already needs no chest. */
    @Test
    void aDoorIsNoLoadForAChest() {
        var p = new Site().mc.player;
        var inv = p.getInventory();
        inv.clearContent();
        var door = Map.of(Items.OAK_PLANKS, 4, Items.OAK_SLAB, 3, Items.OAK_STAIRS, 2, Items.OAK_DOOR, 1, Items.TORCH, 1);
        assertEquals(0, GatherRun.slotsToBring(p, door));
        assertEquals(5, GatherRun.slotsToBring(p, Map.of(Items.COBBLESTONE, 300)));
        for (int i = 0; i < 4; i++) inv.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
        assertEquals(0, GatherRun.slotsToBring(p, Map.of(Items.COBBLESTONE, 300)), "44 to go");
        assertEquals(6, GatherRun.slotsToBring(p, Map.of(Items.COBBLESTONE, 640)), "384 to go: six stacks");
    }
}
