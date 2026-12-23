package mcbc.mixin;

import java.util.function.BooleanSupplier;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code mcbc.clientRate=step} ({@link mcbc.ClientRate}): the integrated server skips a tick while it is ahead of the
 *  client. Off (no effect) in every other mode. For tests only. */
@Mixin(IntegratedServer.class)
public abstract class StepServerMixin {
    @Inject(method = "tickServer", at = @At("HEAD"), cancellable = true)
    private void mcbc$step(BooleanSupplier hasTime, CallbackInfo ci) {
        if (!mcbc.ClientRate.serverSkip((IntegratedServer) (Object) this)) return;
        if (mcbc.ClientRate.RETRY_NANOS > 0) ((ServerTimeAccessor) this).mcbc$setNextTick(net.minecraft.util.Util.getNanos() + mcbc.ClientRate.RETRY_NANOS);
        ci.cancel();
    }

    @Inject(method = "tickServer", at = @At("RETURN"))
    private void mcbc$stepped(BooleanSupplier hasTime, CallbackInfo ci) { mcbc.ClientRate.serverTicked((IntegratedServer) (Object) this); }
}
