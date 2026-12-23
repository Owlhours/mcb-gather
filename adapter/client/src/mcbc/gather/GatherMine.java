package mcbc.gather;

import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;

/**
 * Who mines for gathering: Baritone ({@link GatherBaritone}, the default) or, with -Dmcbc.ownMine=on, the own miner ({@link OwnMine}:
 * {@link mcb.bot.MinePlan} picks the block and a stance, {@link OwnWalk} walks there, the dig step's aim-free break breaks it).
 */
final class GatherMine {
    private GatherMine() { }

    static boolean mine(List<Block> blocks, Set<BlockPos> never) { return OwnMine.FLAG ? OwnMine.start(blocks, never) : GatherBaritone.mine(blocks, never); }
    static void mine(List<Block> blocks) { mine(blocks, Set.of()); }
    /** The items the step counts (what a drop must be to be worth walking onto). */
    static void items(java.util.Collection<net.minecraft.world.item.Item> items) { OwnMine.wantedItems = java.util.Set.copyOf(items); }
    static boolean mining() { return OwnMine.FLAG ? OwnMine.active() || OwnMine.handed && GatherBaritone.mining() : GatherBaritone.mining(); }
    static void context(mcb.schem.Schem schem, net.minecraft.core.BlockPos origin) { if (OwnMine.FLAG) OwnMine.context(schem, origin); }
}
