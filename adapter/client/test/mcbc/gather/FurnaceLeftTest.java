package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** What a smelt did not use comes back out of the furnace: the plan only counts what is carried. */
class FurnaceLeftTest {
    final Client c = new Client();
    final BlockPos at = new BlockPos(2, 64, 0);
    final net.minecraft.world.SimpleContainer in = new net.minecraft.world.SimpleContainer(3);
    GatherRun r;

    Object smelt(int times, int coal, int fuelCount) {
        c.level.blocks.put(at, Blocks.FURNACE.defaultBlockState());
        c.hands.furnaces.put(at, in);
        Recipe stone = Recipe.smelt("minecraft:stone", "stone", List.of("cobblestone"), 200);
        GameFacts f = Client.facts(stone);
        var sr = Client.make(net.minecraft.world.item.crafting.SmeltingRecipe.class);
        Client.set(net.minecraft.world.item.crafting.SingleItemRecipe.class, "input", sr, net.minecraft.world.item.crafting.Ingredient.of(Items.COBBLESTONE));
        f.recipes.put("minecraft:stone", sr);
        for (int n = times, i = 0; n > 0; n -= 64, i++) c.me.getInventory().setItem(i, new ItemStack(Items.COBBLESTONE, Math.min(64, n)));
        c.me.getInventory().setItem(8, new ItemStack(Items.COAL, coal));
        r = c.run(new BlockPos(0, 64, 0), Map.of("stone", times), null, f);
        return Client.action(r, "SmeltAction", new mcb.gather.Step.Smelt(stone, times, "coal", fuelCount));
    }

    /** One item done: 1 cobblestone to 1 stone, a coal for every 8. */
    int done;
    void burn() {
        if (in.getItem(0).isEmpty()) return;
        if (done++ % 8 == 0) in.getItem(1).shrink(1);
        in.getItem(0).shrink(1);
        if (in.getItem(2).isEmpty()) in.setItem(2, new ItemStack(Items.STONE)); else in.getItem(2).grow(1);
    }

    /** 160 stone in the plan, 20 coal: 64 go in at a time, 8 coal burn, 12 are left. */
    @Test void theUnusedFuelComesBack() {
        Object a = smelt(160, 20, 20);
        String end = null;
        for (int i = 0; i < 400 && end == null; i++) { end = c.play(a, 1); if (i > 10) burn(); }
        assertEquals("ok", end);
        assertEquals(64, GatherRun.count(c.me, Items.STONE));
        assertEquals(12, GatherRun.count(c.me, Items.COAL));
        assertTrue(in.isEmpty());
    }

    /** The output is taken 8 at a time, not a click for every item. */
    @Test void eightAtATime() {
        Object a = smelt(32, 4, 4);
        String end = null;
        for (int i = 0; i < 400 && end == null; i++) { end = c.play(a, 1); if (i > 10) burn(); }
        assertEquals("ok", end);
        assertEquals(32, GatherRun.count(c.me, Items.STONE));
        assertEquals(4, c.hands.takes);
    }

    /** Stopped half way (a pause, lava): nothing stays inside. */
    @Test void aStoppedSmeltIsEmptied() throws Exception {
        Object a = smelt(32, 4, 4);
        for (int i = 0; i < 30; i++) c.play(a, 1);
        for (int i = 0; i < 5; i++) burn();
        var stop = Class.forName("mcbc.gather.GatherRun$Action").getDeclaredMethod("stop", net.minecraft.client.Minecraft.class);
        stop.setAccessible(true);
        stop.invoke(a, c.mc);
        assertEquals(27, GatherRun.count(c.me, Items.COBBLESTONE));
        assertEquals(5, GatherRun.count(c.me, Items.STONE));
        assertEquals(3, GatherRun.count(c.me, Items.COAL));
        assertTrue(in.isEmpty());
        assertSame(c.me.inventoryMenu, c.me.containerMenu);
    }

    /** A furnace that was there before, with things in it: nothing of it is used or taken; the run goes elsewhere. */
    @Test void whatTheOwnerHadInItIsNotTouched() {
        in.setItem(0, new ItemStack(Items.COBBLESTONE, 50));
        in.setItem(1, new ItemStack(Items.COAL, 30));
        Object a = smelt(5, 2, 1);
        String end = null;
        for (int i = 0; i < 400 && end == null; i++) end = c.play(a, 1);
        assertTrue(end != null && end.contains("is in use"), end);
        assertEquals(50, in.getItem(0).getCount());
        assertEquals(30, in.getItem(1).getCount());
        assertEquals(0, GatherRun.count(c.me, Items.STONE));
        assertEquals(5, GatherRun.count(c.me, Items.COBBLESTONE));
        assertSame(c.me.inventoryMenu, c.me.containerMenu);
    }

    /** Finished output left in somebody's furnace stays there. */
    @Test void somebodysFinishedOutputStays() {
        in.setItem(2, new ItemStack(Items.IRON_INGOT, 5));
        Object a = smelt(5, 2, 1);
        String end = null;
        for (int i = 0; i < 400 && end == null; i++) end = c.play(a, 1);
        assertTrue(end != null && end.contains("is in use"), end);
        assertEquals(5, in.getItem(2).getCount());
        assertEquals(0, GatherRun.count(c.me, Items.IRON_INGOT));
    }
}
