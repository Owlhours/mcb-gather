package mcbc.mixin;

import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Gathering's aim-free break (AimFree): after Baritone's tick set its inputs, let go of the jump it holds in shallow water. */
@Mixin(LocalPlayer.class)
public abstract class AimFreeMixin {
    @Inject(method = "aiStep", at = @At("HEAD"))
    private void mcbc$ground(CallbackInfo ci) { mcbc.gather.AimFree.beforeAiStep((LocalPlayer) (Object) this); }
}
