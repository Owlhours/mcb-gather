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

/** A container that opened late is closed before a craft in the hand grid: its clicks would go nowhere. */
class CraftLateMenuTest {
    @Test void theCraftIsMadeAllTheSame() {
        Client c = new Client();
        c.me.getInventory().setItem(0, new ItemStack(Items.OAK_LOG, 10));
        Recipe planks = Recipe.craft("minecraft:oak_planks", true, "oak_planks", 4, List.of(List.of("oak_log")));
        GameFacts f = Client.facts(planks);
        f.recipes.put(planks.id(), Client.shapeless(net.minecraft.world.item.crafting.Ingredient.of(Items.OAK_LOG)));
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("oak_planks", 4), null, f);
        c.me.containerMenu = net.minecraft.world.inventory.ChestMenu.threeRows(7, c.me.getInventory(), new net.minecraft.world.SimpleContainer(27));
        assertEquals("ok", c.play(Client.action(r, "CraftAction", new mcb.gather.Step.Craft(planks, 1)), 200));
        assertEquals(4, GatherRun.count(c.me, Items.OAK_PLANKS));
    }
}
