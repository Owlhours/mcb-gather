package mcbc.mixin;

import mcbc.gather.BaseGuard;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A gathering run's base guard ({@link BaseGuard}) at the one place every client block break and use goes through:
 * Baritone's walks and mining, the run's own clicks, anything. No break in the player's base, and no block put down
 * there. Refused before a packet is sent, and before {@link BreakResumeMixin} takes a break up again (it is listed after
 * this one). No guard, no effect.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class BaseGuardMixin {
    @Inject(method = "startDestroyBlock", at = @At("HEAD"), cancellable = true)
    private void mcbc$guardStart(BlockPos pos, Direction face, CallbackInfoReturnable<Boolean> cir) {
        if (!BaseGuard.allowsBreak(pos)) cir.setReturnValue(false);
    }

    @Inject(method = "continueDestroyBlock", at = @At("HEAD"), cancellable = true)
    private void mcbc$guardContinue(BlockPos pos, Direction face, CallbackInfoReturnable<Boolean> cir) {
        if (!BaseGuard.allowsBreak(pos)) {
            ((MultiPlayerGameMode) (Object) this).stopDestroyBlock();
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "destroyBlock", at = @At("HEAD"), cancellable = true)
    private void mcbc$guardDestroy(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (!BaseGuard.allowsBreak(pos)) cir.setReturnValue(false);
    }

    @Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
    private void mcbc$guardUse(LocalPlayer player, InteractionHand hand, BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) {
        if (!BaseGuard.allowsUse(player, hand, hit)) cir.setReturnValue(InteractionResult.FAIL);
    }
}
