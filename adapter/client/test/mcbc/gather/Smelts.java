package mcbc.gather;

import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import mcb.gather.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** A run that smelts cobblestone on coal, for the station tests: slots 0 and 1 hold them. */
final class Smelts {
    private Smelts() { }

    static final Recipe STONE = Recipe.smelt("minecraft:stone", "stone", List.of("cobblestone"), 200);

    static GatherRun run(Client c, int times) {
        GameFacts f = Client.facts(STONE);
        var sr = Client.make(net.minecraft.world.item.crafting.SmeltingRecipe.class);
        Client.set(net.minecraft.world.item.crafting.SingleItemRecipe.class, "input", sr, net.minecraft.world.item.crafting.Ingredient.of(Items.COBBLESTONE));
        f.recipes.put(STONE.id(), sr);
        c.me.getInventory().setItem(0, new ItemStack(Items.COBBLESTONE, times));
        c.me.getInventory().setItem(1, new ItemStack(Items.COAL, 1));
        return c.run(new BlockPos(20, 64, 20), Map.of("stone", times), null, f);
    }

    static Object action(GatherRun r, int times) { return Client.action(r, "SmeltAction", new Step.Smelt(STONE, times, "coal", 1)); }
}
