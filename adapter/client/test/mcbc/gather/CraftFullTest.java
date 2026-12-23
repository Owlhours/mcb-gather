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

/** Crafting with no slot for the result: the step fails (the run then ends with a reason), it is not "done" for ever. */
class CraftFullTest {
    @Test void noRoomForTheResultIsAFailure() {
        Client c = new Client();
        var inv = c.me.getInventory();
        inv.setItem(0, new ItemStack(Items.OAK_LOG, 10));
        for (int i = 1; i < 36; i++) inv.setItem(i, new ItemStack(Items.DIRT, 64));
        Recipe planks = Recipe.craft("minecraft:oak_planks", true, "oak_planks", 4, List.of(List.of("oak_log")));
        GameFacts f = Client.facts(planks);
        var ing = net.minecraft.world.item.crafting.Ingredient.of(Items.OAK_LOG);
        f.recipes.put(planks.id(), Client.shapeless(ing));
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("oak_planks", 4), null, f);
        String end = c.play(Client.action(r, "CraftAction", new mcb.gather.Step.Craft(planks, 1)), 700);
        assertEquals(0, GatherRun.count(c.me, Items.OAK_PLANKS));
        assertEquals(10, GatherRun.count(c.me, Items.OAK_LOG));
        assertNotNull(end);
        assertNotEquals("ok", end);
    }
}
