package mcbc.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The run recorder: every change of a cell in a loaded chunk of the integrated server (returns the old state, null = no change). */
@Mixin(LevelChunk.class)
public abstract class RecChunkMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void mcbc$recSet(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> cir) {
        if (!mcbc.record.Recorder.active) return;
        BlockState prev = cir.getReturnValue();
        if (prev == null || prev == state) return;
        if (((LevelChunk) (Object) this).getLevel() instanceof ServerLevel sl) mcbc.record.Recorder.blockChanged(sl, pos.getX(), pos.getY(), pos.getZ(), prev, state);
    }
}
