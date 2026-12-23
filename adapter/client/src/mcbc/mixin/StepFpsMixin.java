package mcbc.mixin;

import com.mojang.blaze3d.platform.FramerateLimitTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** {@code mcbc.clientRate=step} ({@link mcbc.ClientRate#frameLimit}): no fewer frames than the step clock needs. */
@Mixin(FramerateLimitTracker.class)
public abstract class StepFpsMixin {
    @Inject(method = "getFramerateLimit", at = @At("RETURN"), cancellable = true)
    private void mcbc$step(CallbackInfoReturnable<Integer> cir) {
        int limit = cir.getReturnValueI(), use = mcbc.ClientRate.frameLimit(limit);
        if (use != limit) cir.setReturnValue(use);
    }
}
