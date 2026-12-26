package mcbc.gather;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Is the player shut into a small pocket, and which natural blocks round it may be dug to get out? */
final class ShutIn {
    private ShutIn() { }

    /** More places to stand than this: there is room to walk, not a pocket. */
    private static final int POCKET = 12;

    /** Terrain as the world makes it. Nothing a player builds with is meant to be here (no cobblestone, planks, bricks). */
    private static final Set<Block> NATURAL = Set.of(Blocks.STONE, Blocks.DEEPSLATE, Blocks.GRANITE, Blocks.DIORITE, Blocks.ANDESITE, Blocks.TUFF,
        Blocks.DIRT, Blocks.GRASS_BLOCK, Blocks.COARSE_DIRT, Blocks.ROOTED_DIRT, Blocks.PODZOL, Blocks.GRAVEL, Blocks.SAND, Blocks.RED_SAND, Blocks.CLAY, Blocks.MUD);

    /** The natural blocks at foot and head height beside the pocket round {@code feet}; empty when there is a way to walk. */
    static Set<BlockPos> blocksToDig(BlockGetter level, BlockPos feet) {
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> todo = new ArrayDeque<>();
        seen.add(feet.immutable());
        todo.add(feet.immutable());
        Set<BlockPos> dig = new HashSet<>();
        while (!todo.isEmpty()) {
            BlockPos at = todo.poll();
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos side = at.relative(d), to = null;
                if (open(level, side) && open(level, side.above())) {
                    to = side;
                    for (int drop = 0; drop < 3 && open(level, to.below()); drop++) to = to.below();
                } else if (!open(level, side) && open(level, side.above()) && open(level, side.above(2)) && open(level, at.above(2))) {
                    to = side.above();
                } else {
                    for (BlockPos p : new BlockPos[] {side, side.above()}) if (NATURAL.contains(level.getBlockState(p).getBlock())) dig.add(p.immutable());
                }
                if (to != null && seen.add(to.immutable())) {
                    if (seen.size() > POCKET) return Set.of();
                    todo.add(to.immutable());
                }
            }
        }
        return dig;
    }

    /** Can a player stand in it? A door or gate that a hand opens counts: there is no need to dig beside one. */
    private static boolean open(BlockGetter level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        if (s.getBlock() instanceof DoorBlock door) return door.type().canOpenByHand();
        return s.getBlock() instanceof FenceGateBlock || s.getCollisionShape(level, p).isEmpty();
    }
}
