package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import mcb.gather.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

/** One smelt over several furnaces: all filled first, then round them for the output. */
class BatchSmeltTest {
    final Client c = new Client();
    final Map<SimpleContainer, Integer> done = new java.util.IdentityHashMap<>();
    /** The most furnaces that had something to smelt at one time. */
    int atOnce;

    void burn() {
        int busy = 0;
        for (SimpleContainer in : c.hands.furnaces.values()) {
            if (in.getItem(0).isEmpty()) continue;
            busy++;
            if (done.merge(in, 1, Integer::sum) % 8 == 1) in.getItem(1).shrink(1);
            in.getItem(0).shrink(1);
            if (in.getItem(2).isEmpty()) in.setItem(2, new ItemStack(Items.STONE)); else in.getItem(2).grow(1);
        }
        atOnce = Math.max(atOnce, busy);
    }

    SimpleContainer stands(BlockPos at) {
        SimpleContainer in = new SimpleContainer(3);
        c.level.blocks.put(at, Blocks.FURNACE.defaultBlockState());
        c.hands.furnaces.put(at, in);
        return in;
    }

    /** 96 cobblestone and 12 coal for three loads of 32; {@code carried} furnaces in the bag. */
    String smelt(int carried) { return smelt(carried, () -> false); }

    /** {@code mobs}: asked every tick until it is true once; then the step is broken off, as when care has the player. */
    String smelt(int carried, java.util.function.BooleanSupplier mobs) {
        Recipe stone = Recipe.smelt("minecraft:stone", "stone", List.of("cobblestone"), 200);
        GameFacts f = Client.facts(stone);
        var sr = Client.make(net.minecraft.world.item.crafting.SmeltingRecipe.class);
        Client.set(net.minecraft.world.item.crafting.SingleItemRecipe.class, "input", sr, net.minecraft.world.item.crafting.Ingredient.of(Items.COBBLESTONE));
        f.recipes.put("minecraft:stone", sr);
        c.me.getInventory().setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        c.me.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 32));
        c.me.getInventory().setItem(2, new ItemStack(Items.COAL, 12));
        if (carried > 0) c.me.getInventory().setItem(3, new ItemStack(Items.FURNACE, carried));
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("stone", 96), null, f);
        var load = new Step.Smelt.Load(32, 4);
        Object a = Client.action(r, "BatchSmeltAction", new Step.Smelt(stone, 96, "coal", 12, Map.of("cobblestone", 96), List.of(load, load, load)));
        String end = null;
        boolean once = true;
        for (int i = 0; i < 9000 && end == null; i++) {
            end = c.play(a, 1);
            if (i % 10 == 0) burn();
            if (end != null || !once || !mobs.getAsBoolean()) continue;
            once = false;
            ((GatherRun.Action) a).stop(c.mc);
            if (c.me.containerMenu != c.me.inventoryMenu) c.me.closeContainer();
            a = Client.get(GatherRun.class, "stillSmelting", r);
            if (a == null) return "forgotten";
        }
        return end;
    }

    @Test void threeFurnacesSmeltAtOnce() {
        stands(new BlockPos(2, 64, 0));
        stands(new BlockPos(0, 64, 2));
        stands(new BlockPos(2, 64, 2));
        assertEquals("ok", smelt(0));
        assertEquals(96, GatherRun.count(c.me, Items.STONE));
        assertEquals(0, GatherRun.count(c.me, Items.COAL));
        assertEquals(3, atOnce);
        assertTrue(c.hands.furnaces.values().stream().allMatch(SimpleContainer::isEmpty));
    }

    /** One stands there and none is carried: its load is smelted, the rest stays in the bag for the next plan. */
    @Test void withoutMoreFurnacesTheFirstLoadIsSmelted() {
        stands(new BlockPos(2, 64, 0));
        assertEquals("ok", smelt(0));
        assertEquals(32, GatherRun.count(c.me, Items.STONE));
        assertEquals(64, GatherRun.count(c.me, Items.COBBLESTONE));
    }

    @Test void theCarriedFurnacesArePutDown() {
        stands(new BlockPos(2, 64, 0));
        assertEquals("ok", smelt(2));
        assertEquals(96, GatherRun.count(c.me, Items.STONE));
        assertEquals(0, GatherRun.count(c.me, Items.FURNACE));
        assertEquals(3, atOnce);
    }

    @Test void somebodysFurnaceIsPassedBy() {
        stands(new BlockPos(2, 64, 0));
        SimpleContainer theirs = stands(new BlockPos(0, 64, 2));
        theirs.setItem(1, new ItemStack(Items.COAL, 30));
        stands(new BlockPos(2, 64, 2));
        assertEquals("ok", smelt(1));
        assertEquals(30, theirs.getItem(1).getCount());
        assertTrue(GatherRun.count(c.me, Items.STONE) >= 32, "" + GatherRun.count(c.me, Items.STONE));
    }

    /** The switch splits a smelt out in the open, never in the base (more furnaces would be left standing there). */
    @Test void onlyOneFurnaceInTheBase() {
        int was = GatherRun.furnaces;
        GatherRun.furnaces = 4;
        try {
            GameFacts f = Client.facts();
            stands(new BlockPos(2, 64, 0));
            stands(new BlockPos(0, 64, 2));
            GatherRun open = c.run(new BlockPos(0, 64, 0), Map.of("stone", 1), null, f);
            open.start(c.mc);
            open.shareSmelts(c.mc, f.planner);
            assertEquals(4, f.planner.maxFurnaces);
            assertEquals(2, f.planner.furnacesNear);
            Storage st = new Storage(new BlockPos(0, 64, 0), 32);
            Storage.Box b = new Storage.Box(new BlockPos(2, 64, 4), null, "chest");
            b.read = true;
            st.boxes.add(b);
            GatherRun home = c.run(new BlockPos(0, 64, 0), Map.of("stone", 1), st, f);
            home.start(c.mc);
            home.shareSmelts(c.mc, f.planner);
            assertEquals(1, f.planner.maxFurnaces);
        } finally {
            GatherRun.furnaces = was;
        }
    }

    /** Mobs came with the furnaces filled: the step was planned again, and what lay in them was forgotten. */
    @Test void brokenOffWhileItSmeltsNothingIsForgotten() {
        for (int i = 0; i < 3; i++) stands(new BlockPos(i == 1 ? 0 : 2, 64, i == 0 ? 0 : 2));
        assertEquals("ok", smelt(0, () -> atOnce == 3));
        assertEquals(96, GatherRun.count(c.me, Items.STONE));
        assertTrue(c.hands.furnaces.values().stream().allMatch(SimpleContainer::isEmpty));
    }

    /** With one filled and the others not: that one is emptied, the rest is in the bag for the next plan. */
    @Test void brokenOffWhileFillingTheFirstIsEmptied() {
        for (int i = 0; i < 3; i++) stands(new BlockPos(i == 1 ? 0 : 2, 64, i == 0 ? 0 : 2));
        assertEquals("ok", smelt(0, () -> atOnce == 1));
        assertEquals(96, GatherRun.count(c.me, Items.STONE) + GatherRun.count(c.me, Items.COBBLESTONE));
        assertTrue(c.hands.furnaces.values().stream().allMatch(SimpleContainer::isEmpty));
    }
}
