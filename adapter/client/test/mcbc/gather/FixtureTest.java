package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

/** Storage paths that hold: exact takes, a full inventory, a haul left at the site's chest. */
class FixtureTest {
    final Client c = new Client();

    @Test void takesExactlyWhatIsWanted() {
        var box = c.chest(new BlockPos(2, 64, 0));
        box.setItem(0, new ItemStack(Items.STONE, 64));
        box.setItem(5, new ItemStack(Items.STONE, 64));
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        st.boxes.add(b);
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("stone", 70), st);
        assertEquals("ok", c.play(Client.action(r, "SurveyAction"), 100));
        assertEquals(128, b.count(Items.STONE));
        assertEquals("ok", c.play(Client.action(r, "HaulAction", Map.of(Items.STONE, 70), null), 100));
        assertEquals(70, GatherRun.count(c.me, Items.STONE));
        assertEquals(58, box.countItem(Items.STONE));
        assertEquals(58, b.count(Items.STONE));
        assertTrue(c.me.inventoryMenu.getCarried().isEmpty());
    }

    @Test void aFullInventoryLosesNothing() {
        var box = c.chest(new BlockPos(2, 64, 0));
        box.setItem(0, new ItemStack(Items.STONE, 64));
        for (int i = 0; i < 36; i++) c.me.getInventory().setItem(i, new ItemStack(Items.IRON_PICKAXE));
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        st.boxes.add(new Storage.Box(new BlockPos(2, 64, 0), null, "chest"));
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("stone", 10), st);
        c.play(Client.action(r, "SurveyAction"), 100);
        assertEquals("could not take anything out of storage", c.play(Client.action(r, "HaulAction", Map.of(Items.STONE, 10), null), 100));
        assertEquals(64, box.countItem(Items.STONE));
    }
}
