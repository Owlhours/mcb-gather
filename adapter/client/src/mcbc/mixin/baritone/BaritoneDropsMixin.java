package mcbc.mixin.baritone;

import java.lang.invoke.MethodHandles;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import mcbc.gather.BlockDrops;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.loot.LootParams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Baritone rolls a block's loot table on a stub level that has no server and whose registries hold no loot tables.
 * With Fabric API installed that is a NullPointerException (LootUtil: level.getServer().reloadableRegistries()), without
 * it an empty table: either way Baritone keeps "drops nothing" for the block and never walks to its dropped items.
 * Baritone keeps each answer for the life of the game; here it forgets them in another world of one's own (what was
 * answered on somebody else's server, the block itself, is wrong in one's own world: stone drops cobblestone).
 * In a config of its own that is not required, as Baritone is optional.
 * Newer ones read the game's own loot tables and have no field "drops": there this does nothing.
 */
@Pseudo
@Mixin(targets = "baritone.api.utils.BlockOptionalMeta", remap = false)
abstract class BaritoneDropsMixin {
    /** Baritone's answers by block; null: a newer Baritone, which needs no help. */
    @Unique private static final Map<?, ?> mcbc$drops = mcbc$answers();

    @Unique private static Map<?, ?> mcbc$answers() {
        try {
            Field f = MethodHandles.lookup().lookupClass().getDeclaredField("drops");   // (the class this is mixed into)
            f.setAccessible(true);
            return (Map<?, ?>) f.get(null);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }
    /** The own server asked last (null: none yet). */
    @Unique private static WeakReference<MinecraftServer> mcbc$from = new WeakReference<>(null);

    /** (the method is synchronized: nobody else is at the map) */
    @Inject(method = "drops(Lnet/minecraft/world/level/block/Block;)Ljava/util/List;", at = @At("HEAD"), remap = false, require = 0)
    private static void mcbc$forget(Block block, CallbackInfoReturnable<List<?>> cir) {
        if (mcbc$drops == null) return;
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer now = mc == null ? null : mc.getSingleplayerServer();
        if (now == null || mcbc$from.refersTo(now)) return;   // (what our own server said is the better answer elsewhere too)
        mcbc$drops.clear();
        mcbc$from = new WeakReference<>(now);
    }

    @Inject(method = "getDrops", at = @At("HEAD"), cancellable = true, remap = false)
    private static void mcbc$drops(Block block, LootParams.Builder ask, CallbackInfoReturnable<List<ItemStack>> cir) {
        if (mcbc$drops == null) return;
        Minecraft mc = Minecraft.getInstance();
        cir.setReturnValue(BlockDrops.of(block, mc == null ? null : mc.getSingleplayerServer()));
    }
}
