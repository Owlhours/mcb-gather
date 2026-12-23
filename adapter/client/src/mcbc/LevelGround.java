package mcbc;

import mcb.gather.Ground;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

/** The client's level as {@link Ground}. Make one per choice: it remembers the last block it looked at. */
public final class LevelGround implements Ground {
    private final Level level;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(), other = new BlockPos.MutableBlockPos();
    private BlockState state;

    public LevelGround(Level level) { this.level = level; }

    private BlockState at(int x, int y, int z) {
        if (state == null || pos.getX() != x || pos.getY() != y || pos.getZ() != z) state = level.getBlockState(pos.set(x, y, z));
        return state;
    }

    @Override public boolean loaded(int x, int y, int z) { return level.hasChunkAt(other.set(x, y, z)); }
    @Override public boolean air(int x, int y, int z) { return at(x, y, z).isAir(); }
    @Override public boolean fullTop(int x, int y, int z) { BlockState s = at(x, y, z); return s.isFaceSturdy(level, pos, Direction.UP); }
    @Override public boolean mud(int x, int y, int z) { return at(x, y, z).is(Blocks.MUD); }
    @Override public boolean magma(int x, int y, int z) { return at(x, y, z).is(Blocks.MAGMA_BLOCK); }
    @Override public boolean leavesOrLog(int x, int y, int z) { BlockState s = at(x, y, z); return s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS); }
    @Override public boolean replaceable(int x, int y, int z) { return at(x, y, z).canBeReplaced(); }
    @Override public boolean snowLayer(int x, int y, int z) { return at(x, y, z).getBlock() instanceof SnowLayerBlock; }
    @Override public boolean fluid(int x, int y, int z) { return !at(x, y, z).getFluidState().isEmpty(); }
    @Override public boolean water(int x, int y, int z) { return level.getFluidState(other.set(x, y, z)).is(FluidTags.WATER); }
    @Override public boolean collides(int x, int y, int z) { BlockState s = at(x, y, z); return !s.getCollisionShape(level, pos).isEmpty(); }
}
