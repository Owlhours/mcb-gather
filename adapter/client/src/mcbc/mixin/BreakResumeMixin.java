package mcbc.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A break that Baritone drops for a few ticks goes on where it was, instead of starting again from zero.
 *
 * <p>Baritone breaks blocks by calling startDestroyBlock / continueDestroyBlock itself, and hides the break from the
 * vanilla client between its ticks (it clears isDestroying after each tick and sets it back the next). On any tick its
 * click is not held (its aim check failed, or the crosshair slipped to the next block) it forgets the break, and the
 * next click calls startDestroyBlock again: a new START_DESTROY_BLOCK, progress back to 0, on the same block. No abort
 * is sent, so the server only sees a second start ("abort destroying since another started"). In water the bot bobs
 * (Baritone holds jump), the aim slips every 10-200 ticks, and a log or sand block that needs 300+ ticks off the ground
 * (x1/5) or with the eyes under water (x1/5 again) never finishes: the bot "mines" the same block for minutes.
 *
 * <p>Here: a start on the block the client was already breaking, within {@link #GAP} ticks of the last progress, with
 * the same block state and the same item, and progress under 1, resumes that break (isDestroying back on, progress
 * kept, no packet). The server never had it stopped (no abort went out), so its own clock still runs from the first
 * start, and the client's progress, which did not count the gap, finishes no sooner than the server allows.
 * {@code -Dmcbc.breakResume=off} turns it off.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class BreakResumeMixin {
    private static final int GAP = 20;
    private static final boolean ON = !"off".equalsIgnoreCase(System.getProperty("mcbc.breakResume", System.getenv().getOrDefault("MCBC_BREAK_RESUME", "on")));

    @Shadow @Final private Minecraft minecraft;
    @Shadow private BlockPos destroyBlockPos;
    @Shadow private ItemStack destroyingItem;
    @Shadow private float destroyProgress;
    @Shadow private boolean isDestroying;

    private long mcbc$lastProgress = Long.MIN_VALUE;
    private BlockState mcbc$state;

    @Inject(method = "startDestroyBlock", at = @At("HEAD"), cancellable = true)
    private void mcbc$resume(BlockPos pos, Direction d, CallbackInfoReturnable<Boolean> cir) {
        var p = minecraft.player;
        var level = minecraft.level;
        if (p == null || level == null) return;
        if (isDestroying && pos.equals(destroyBlockPos)) return;   // vanilla: nothing to do
        if (ON && !isDestroying && pos.equals(destroyBlockPos) && destroyProgress > 0 && destroyProgress < 1
                && !p.getAbilities().instabuild && level.getGameTime() - mcbc$lastProgress <= GAP
                && level.getBlockState(pos) == mcbc$state && ItemStack.isSameItemSameComponents(p.getMainHandItem(), destroyingItem)) {
            isDestroying = true;
            cir.setReturnValue(true);
            return;
        }
    }

    @Inject(method = "continueDestroyBlock", at = @At("RETURN"))
    private void mcbc$progressed(BlockPos pos, Direction d, CallbackInfoReturnable<Boolean> cir) {
        if (isDestroying && pos.equals(destroyBlockPos) && minecraft.level != null) {
            mcbc$lastProgress = minecraft.level.getGameTime();
            mcbc$state = minecraft.level.getBlockState(pos);
        }
    }
}
