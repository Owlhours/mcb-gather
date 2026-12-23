package mcbc.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.world.TickRateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lets the client tick FASTER than 20/s when the server's tick rate is raised ({@code /tick rate N}, N > 20).
 *
 * <p>Vanilla 26.2 {@code Minecraft.getTickTargetMillis} returns {@code max(50 ms, server ms per tick)}: the client
 * follows a slower server but never a faster one, so the player (moved by the client) runs in real time while the
 * server runs N/20 times faster. With {@code mcbc.clientRate=follow|lock} ({@link mcbc.ClientRate}) the
 * client's tick target is the server's ms per tick, with no 50 ms floor. Off by default: no change at all then.
 * For tests only. The client still runs at most 10 ticks per frame (Minecraft.runTick).</p>
 */
@Mixin(Minecraft.class)
public abstract class ClientRateMixin {
    @Inject(method = "getTickTargetMillis", at = @At("HEAD"), cancellable = true)
    private void mcbc$followServerRate(float def, CallbackInfoReturnable<Float> cir) {
        if (!mcbc.ClientRate.FOLLOW) return;
        Minecraft mc = (Minecraft) (Object) this;
        if (mc.level == null || mc.getSingleplayerServer() == null) return;   // (never on a real server, whatever its rate)
        TickRateManager t = mc.level.tickRateManager();
        if (t.runsNormally()) cir.setReturnValue(mcbc.ClientRate.target(t.millisecondsPerTick()));
    }
}
