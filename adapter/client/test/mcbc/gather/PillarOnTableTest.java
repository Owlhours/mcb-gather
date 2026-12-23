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

/** The own walker's pillar and bridge from the top of a crafting table: it sneaks, or the click opens the table and no block goes down. */
class PillarOnTableTest {
    final Client c = new Client();
    final mcbc.BotInput input = new mcbc.BotInput();
    final BlockPos table = new BlockPos(0, 63, 0);

    PillarOnTableTest() {
        Client.set(OwnWalk.class, "input", null, input);
        Client.set(OwnWalk.class, "footingFloors", null, Map.of("dirt", 0));
        c.level.blocks.put(table, Blocks.CRAFTING_TABLE.defaultBlockState());
        c.me.getInventory().setItem(0, new ItemStack(Items.DIRT, 5));
    }

    static boolean step(String name, Object... a) {
        try {
            for (var m : OwnWalk.class.getDeclaredMethods()) if (m.getName().equals(name)) { m.setAccessible(true); return (Boolean) m.invoke(null, a); }
            throw new AssertionError(name);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e.getCause() != null ? e.getCause() : e); }
    }

    /** One tick of the step; then the keys it holds are the player's, as after the game's own tick. */
    void tick(String name, int... to) {
        Object[] a = new Object[to.length + 2];
        a[0] = c.mc; a[1] = c.me;
        for (int i = 0; i < to.length; i++) a[i + 2] = to[i];
        assertTrue(step(name, a));
        c.me.sneaks = input.sneak;
    }

    @Test void thePillarGoesUp() {
        tick("pillarStep", 0, 65, 0);
        assertTrue(input.jump);
        c.me.at(new BlockPos(0, 65, 0)); c.me.air = true;   // (up in the jump)
        tick("pillarStep", 0, 65, 0);
        tick("pillarStep", 0, 65, 0);
        assertTrue(c.level.getBlockState(new BlockPos(0, 64, 0)).is(Blocks.DIRT), "clicked " + c.hands.used + ", open: " + c.me.containerMenu.getClass().getSimpleName());
        assertSame(c.me.inventoryMenu, c.me.containerMenu);
    }

    /** In the air already when the step begins: no click before the sneaking has reached the server. */
    @Test void notBeforeItSneaks() {
        c.me.at(new BlockPos(0, 65, 0)); c.me.air = true;
        tick("pillarStep", 0, 65, 0);
        assertNull(c.hands.used, "clicked the table");
        tick("pillarStep", 0, 65, 0);
        assertTrue(c.level.getBlockState(new BlockPos(0, 64, 0)).is(Blocks.DIRT));
    }

    @Test void onOrdinaryGroundItDoesNotSneak() {
        c.level.blocks.put(table, Blocks.STONE.defaultBlockState());
        tick("pillarStep", 0, 65, 0);
        assertFalse(input.sneak);
    }

    @Test void theBridgeToo() {
        c.level.blocks.put(new BlockPos(1, 63, 0), Blocks.AIR.defaultBlockState());
        Client.set(net.minecraft.world.entity.Entity.class, "position", c.me, new net.minecraft.world.phys.Vec3(0.8, 64, 0.5));   // (at the edge already)
        tick("bridgeStep", 0, 64, 0, 1, 64, 0);
        tick("bridgeStep", 0, 64, 0, 1, 64, 0);
        assertTrue(c.level.getBlockState(new BlockPos(1, 63, 0)).is(Blocks.DIRT), "clicked " + c.hands.used);
        assertSame(c.me.inventoryMenu, c.me.containerMenu);
    }
}
