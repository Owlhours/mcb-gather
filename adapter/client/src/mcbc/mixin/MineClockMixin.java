package mcbc.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Step mode: Baritone's mining waits for a broken block's drop in game time. It stays for 250 ms of wall time
 * (mineDropLoiterDurationMSThanksLouca): 5 ticks at 1x, 25 at /tick rate 100. On the game clock it is 5 ticks at any
 * rate, also while a search is held at 1x pace ({@link mcbc.StepHold}). These two calls (the deadline, its check) are the
 * only clock MineProcess reads. Its methods are obfuscated, hence every method; without Baritone, or with one that has no
 * such wait, nothing is changed. Lowest priority: if another mod redirects the same calls, its redirect wins (with ours
 * first, its would fail and stop the game).
 */
@Pseudo
@Mixin(targets = "baritone.process.MineProcess", remap = false, priority = 1)
public abstract class MineClockMixin {
    @Redirect(method = "*", at = @At(value = "INVOKE", target = "Ljava/lang/System;currentTimeMillis()J", remap = false), require = 0)
    private static long mcbc$gameTime() {
        return mcbc.ClientRate.LOCK ? mcbc.GameTime.ms() : System.currentTimeMillis();
    }
}
