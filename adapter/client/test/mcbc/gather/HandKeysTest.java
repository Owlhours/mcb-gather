package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import mcb.gather.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

/** Breaking a block by hand in water holds the game's own forward and jump keys: however the step ends, the run's tick lets go of them (the builder takes them for the player's). */
class HandKeysTest {
    final Client c = new Client();
    GatherRun r;

    /** A gather step with a block being broken by hand, both keys down. */
    void breaking() {
        r = c.run(new BlockPos(20, 64, 20), Map.of("oak_log", 1), null, Client.facts());
        Object a = Client.action(r, "GatherAction", new Step.Gather("oak_log", 1, new mcb.gather.Source("oak_log", List.of("oak_log"), List.of(), 2)));
        Client.set(GatherRun.class, "action", r, a);
        GatherRun.tick(c.mc);
        ((GatherRun.GatherAction) a).handPos = new BlockPos(6, 64, 0);
        c.mc.options.keyUp.setDown(true); c.mc.options.keyJump.setDown(true);
    }

    void letGo() {
        assertNotSame(null, r);
        assertFalse(c.mc.options.keyUp.isDown(), "forward still down");
        assertFalse(c.mc.options.keyJump.isDown(), "jump still down");
    }

    @Test void theLastItemComesIn() {
        breaking();
        c.me.getInventory().setItem(0, new ItemStack(Items.OAK_LOG));
        GatherRun.tick(c.mc);
        assertNull(Client.get(GatherRun.class, "action", r), "the step is over");
        letGo();
    }

    @Test void lavaBesideIt() {
        breaking();
        c.level.blocks.put(new BlockPos(-1, 64, 0), Blocks.LAVA.defaultBlockState());
        Client.set(GatherRun.class, "hazardN", r, 3);   // (it looks every 4th tick)
        GatherRun.tick(c.mc);
        assertEquals("walking away from lava", r.phase);
        letGo();
    }

    @Test void aPause() {
        breaking();
        r.pause(c.mc, "test");
        letGo();
    }
}
