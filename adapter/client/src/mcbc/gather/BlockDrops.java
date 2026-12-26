package mcbc.gather;

import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;

/**
 * What a block drops, for Baritone's mining (it walks to the dropped items that count as a drop of what it mines; its
 * own answer is always "nothing", see BaritoneDropsMixin).
 */
public final class BlockDrops {
    private BlockDrops() { }

    /**
     * The block's drops for a netherite pickaxe, as Baritone asks: rolled on the server when it is ours (loot tables are
     * never sent to a client); on somebody else's server, or when the roll fails, the block itself.
     */
    public static List<ItemStack> of(Block b, MinecraftServer server) {
        var key = b.getLootTable();
        if (key.isEmpty()) return List.of();
        if (server != null && server.overworld() != null) {
            try {
                LootParams p = new LootParams.Builder(server.overworld())
                    .withParameter(LootContextParams.ORIGIN, Vec3.ZERO)
                    .withParameter(LootContextParams.BLOCK_STATE, b.defaultBlockState())
                    .withParameter(LootContextParams.TOOL, new ItemStack(Items.NETHERITE_PICKAXE))
                    .create(LootContextParamSets.BLOCK);
                List<ItemStack> out = new java.util.ArrayList<>(server.reloadableRegistries().getLootTable(key.get()).getRandomItems(p, 1L));
                // leaves drop themselves to shears only, which this roll does not hold: a sheared leaf lying is worth the walk too
                if (mcb.gather.Sources.shearsOn() && b instanceof net.minecraft.world.level.block.LeavesBlock && b.asItem() != Items.AIR) out.add(new ItemStack(b.asItem()));
                return out;
            } catch (RuntimeException e) {
                mcbc.McbcMod.event("the drops of " + b + " could not be rolled (" + e + "): taken as itself");
            }
        }
        return b.asItem() == Items.AIR ? List.of() : List.of(new ItemStack(b.asItem()));
    }
}
