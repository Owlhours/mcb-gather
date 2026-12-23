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

/** A screen that is in the way is closed in one tick, and the inventory clicked in the next at the earliest. */
class CloseThenClickTest {
    final Client c = new Client();

    void opened() { c.me.containerMenu = ChestMenu.threeRows(7, c.me.getInventory(), new net.minecraft.world.SimpleContainer(27)); }

    /** Ticks it; no tick closes a screen and then clicks. */
    void ticks(Runnable tick, int n) {
        int clicked = 0;
        for (int i = 0; i < n; i++) {
            int closes = c.me.closes, clicks = c.hands.clicks;
            tick.run();
            assertFalse(c.me.closes > closes && c.hands.clicks > clicks, "closed and clicked in tick " + i);
            clicked += c.hands.clicks - clicks;
        }
        assertTrue(clicked > 0, "nothing clicked");
        assertEquals(1, Math.min(1, c.me.closes), "nothing closed");
    }

    /** The table for the first step lies in the main inventory. */
    @Test void atTheStartOfARound() {
        for (int i = 0; i < 9; i++) c.me.getInventory().setItem(i, new ItemStack(Items.STICK, 5));
        c.me.getInventory().setItem(20, new ItemStack(Items.CRAFTING_TABLE));
        c.me.getInventory().setItem(21, new ItemStack(Items.OAK_LOG, 9));
        Recipe door = Recipe.craft("minecraft:oak_door", false, "oak_door", 3, List.of(List.of("oak_log"), List.of("oak_log"), List.of("oak_log")));
        GameFacts f = Client.facts(door);
        f.recipes.put(door.id(), Client.shapeless(net.minecraft.world.item.crafting.Ingredient.of(Items.OAK_LOG)));
        c.run(new BlockPos(20, 64, 20), Map.of("oak_door", 3), null, f);
        opened();
        ticks(() -> GatherRun.tick(c.mc), 4);
    }

    @Test void beforeAHandCraft() {
        c.me.getInventory().setItem(0, new ItemStack(Items.OAK_LOG, 10));
        Recipe planks = Recipe.craft("minecraft:oak_planks", true, "oak_planks", 4, List.of(List.of("oak_log")));
        GameFacts f = Client.facts(planks);
        f.recipes.put(planks.id(), Client.shapeless(net.minecraft.world.item.crafting.Ingredient.of(Items.OAK_LOG)));
        Object a = Client.action(c.run(new BlockPos(20, 64, 20), Map.of("oak_planks", 4), null, f), "CraftAction", new Step.Craft(planks, 1));
        opened();
        ticks(() -> c.play(a, 1), 4);
    }

    /** A hand full of blocks: an empty slot is swapped in before the next container is opened. */
    @Test void beforeTheNextContainer() {
        for (int i = 0; i < 9; i++) c.me.getInventory().setItem(i, new ItemStack(Items.DIRT, 5));
        BlockPos at = new BlockPos(2, 64, 0);
        c.chest(at);
        GatherRunSurvey.with(c, new Storage.Box(at, null, "chest"));
        GatherRun.tick(c.mc);   // (beside it: next the hand)
        opened();
        ticks(() -> GatherRun.tick(c.mc), 3);
    }
}
