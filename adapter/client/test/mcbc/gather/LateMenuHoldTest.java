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

/** A container that opened late is closed before the next step: with it open nothing can be fetched to the hotbar ("no crafting_table carried"). */
class LateMenuHoldTest {
    @Test void theTableInTheBagIsStillFound() {
        Client c = new Client();
        for (int i = 0; i < 9; i++) c.me.getInventory().setItem(i, new ItemStack(Items.STICK, 5));
        c.me.getInventory().setItem(20, new ItemStack(Items.CRAFTING_TABLE));
        c.me.getInventory().setItem(21, new ItemStack(Items.OAK_LOG, 9));
        Recipe door = Recipe.craft("minecraft:oak_door", false, "oak_door", 3, List.of(List.of("oak_log"), List.of("oak_log"), List.of("oak_log")));
        GameFacts f = Client.facts(door);
        f.recipes.put(door.id(), Client.shapeless(net.minecraft.world.item.crafting.Ingredient.of(Items.OAK_LOG)));
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("oak_door", 3), null, f);
        c.me.containerMenu = net.minecraft.world.inventory.ChestMenu.threeRows(7, c.me.getInventory(), new net.minecraft.world.SimpleContainer(27));
        for (int i = 0; i < 8 && GatherRun.current == r; i++) GatherRun.tick(c.mc);
        assertFalse(String.valueOf(r.endText).contains("carried"), r.endText);
        assertFalse(String.valueOf(r.endText).contains("internal error"), r.endText);
        assertTrue(c.me.getInventory().getSelectedItem().is(Items.CRAFTING_TABLE) || c.level.blocks.containsValue(Blocks.CRAFTING_TABLE.defaultBlockState()), "neither in hand nor down: " + r.log);
    }
}
