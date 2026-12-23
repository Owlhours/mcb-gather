package mcbc.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The run recorder: which block changes the player's own break / use clicks made (cause attribution). */
@Mixin(ServerPlayerGameMode.class)
public abstract class RecGameModeMixin {
    @Inject(method = "destroyBlock", at = @At("HEAD"))
    private void mcbc$recBreak(BlockPos pos, CallbackInfoReturnable<Boolean> cir) { mcbc.record.RecCause.enter(1, pos); }

    @Inject(method = "destroyBlock", at = @At("RETURN"))
    private void mcbc$recBreakEnd(BlockPos pos, CallbackInfoReturnable<Boolean> cir) { mcbc.record.RecCause.exit(); }

    @Inject(method = "useItemOn", at = @At("HEAD"))
    private void mcbc$recUse(ServerPlayer p, Level l, ItemStack s, InteractionHand h, BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) { mcbc.record.RecCause.enter(2, hit.getBlockPos()); }

    @Inject(method = "useItemOn", at = @At("RETURN"))
    private void mcbc$recUseEnd(ServerPlayer p, Level l, ItemStack s, InteractionHand h, BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) { mcbc.record.RecCause.exit(); }
}
