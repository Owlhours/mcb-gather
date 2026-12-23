package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import mcb.gather.Planner;
import mcb.gather.Recipe;
import mcb.gather.Sources;
import net.minecraft.core.BlockPos;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

/**
 * A server that answers late. The step gave the furnace up after 40 ticks and the next one clicked it again; then the
 * first screen came and was loaded, while the server, at the second one, dropped those clicks. The second screen showed
 * an empty furnace, "ok", and so on without end.
 */
class SlowServerTest {
    static final int[] ROUND_TRIPS = {0, 20, 44, 60, 80, 100, 119};
    final BlockPos at = new BlockPos(2, 64, 0);

    /** Runs until {@code n} of the item are carried; how many rounds of that kind it took. */
    private static long rounds(Client c, GatherRun r, String kind, Item what, int n, Runnable world) {
        for (int i = 0; i < 6000 && GatherRun.current == r && GatherRun.count(c.me, what) < n; i++) {
            c.hands.tick(c.me);
            if (c.hands.lost == null) world.run();
            GatherRun.tick(c.mc);
        }
        assertEquals(n, GatherRun.count(c.me, what), "round trip " + c.hands.delay + ": " + r.log.subList(0, Math.min(12, r.log.size())) + " ... " + r.log.size() + " lines, " + r.endText);
        return r.log.stream().filter(l -> l.contains(": " + kind)).count();
    }

    @Test void theFurnaceIsLoadedOnce() {
        for (int rt : ROUND_TRIPS) {
            Client c = new Client();
            c.hands.delay = rt;
            SimpleContainer in = new SimpleContainer(3);
            c.level.blocks.put(at, Blocks.FURNACE.defaultBlockState());
            c.hands.furnaces.put(at, in);
            GatherRun r = Smelts.run(c, 3);
            Client.set(GameFacts.class, "planner", r.facts, new Planner(List.of(Smelts.STONE), Sources.sources(Map.of()), Map.of("coal", 1600)));
            int[] t = {0};
            long n = rounds(c, r, "smelt", Items.STONE, 3, () -> {
                if (++t[0] % 10 != 0 || in.getItem(0).isEmpty()) return;
                in.getItem(0).shrink(1);
                if (in.getItem(2).isEmpty()) in.setItem(2, new ItemStack(Items.STONE)); else in.getItem(2).grow(1);
            });
            assertEquals(1, n, "round trip " + rt + ": " + r.log);
        }
    }

    @Test void theTableIsUsedOnce() {
        for (int rt : ROUND_TRIPS) {
            Client c = new Client();
            c.hands.delay = rt;
            c.hands.tableMakes = new ItemStack(Items.OAK_DOOR, 3);
            c.level.blocks.put(at, Blocks.CRAFTING_TABLE.defaultBlockState());
            c.me.getInventory().setItem(0, new ItemStack(Items.OAK_LOG, 9));
            Recipe door = Recipe.craft("minecraft:oak_door", false, "oak_door", 3, List.of(List.of("oak_log")));
            GameFacts f = Client.facts(door);
            f.recipes.put(door.id(), Client.shapeless(net.minecraft.world.item.crafting.Ingredient.of(Items.OAK_LOG)));
            GatherRun r = c.run(new BlockPos(20, 64, 20), Map.of("oak_door", 3), null, f);
            assertEquals(1, rounds(c, r, "craft", Items.OAK_DOOR, 3, () -> { }), "round trip " + rt + ": " + r.log);
        }
    }

    /** A station that never opens is still given up: three times, and the run ends. */
    @Test void oneThatNeverOpens() {
        Client c = new Client();
        c.level.blocks.put(at, Blocks.FURNACE.defaultBlockState());   // (no furnace behind it: the click does nothing)
        c.me.getInventory().setItem(3, new ItemStack(Items.STICK));
        Object a = Smelts.action(Smelts.run(c, 3), 3);
        c.me.getInventory().setSelectedSlot(3);
        assertNull(c.play(a, 100));
        assertEquals("the furnace did not open", c.play(a, 40));
    }
}
