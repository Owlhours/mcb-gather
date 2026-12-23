package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** The game's own player movement (26.2): forward and jump held, a swimmer gets out onto a bank one block above the water's block, from
 *  water two or more deep. (An older note in Nav said the jump falls 0.1-0.27 short.) */
class WaterExitTest {
    static final class Swimmer extends net.minecraft.client.player.AbstractClientPlayer {
        Swimmer(net.minecraft.client.multiplayer.ClientLevel l) { super(l, new com.mojang.authlib.GameProfile(new java.util.UUID(1, 2), "t")); }
        @Override public boolean isLocalPlayer() { return true; }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return false; }
        @Override public net.minecraft.world.level.GameType gameMode() { return net.minecraft.world.level.GameType.SURVIVAL; }
        @Override protected void pushEntities() { }
        @Override protected void doWaterSplashEffect() { }
        @Override public void playSound(net.minecraft.sounds.SoundEvent s, float v, float q) { }
        @Override public net.minecraft.world.damagesource.DamageSources damageSources() { return Client.make(net.minecraft.world.damagesource.DamageSources.class); }
        @Override public boolean causeFallDamage(double d, float m, net.minecraft.world.damagesource.DamageSource s) { return false; }
        @Override public boolean canSpawnSprintParticle() { return false; }
        void step() { setOldPosAndRot(); baseTick(); setJumping(true); zza = 0.98f; xxa = 0; aiStep(); }
    }

    static int ticksToGetOut(int depth, int surfaceLevel, int bankUp) {
        Client c = new Client();
        for (int x = -4; x <= 0; x++) for (int z = -3; z <= 3; z++) for (int y = 64 - depth; y <= 63; y++)
            c.level.blocks.put(new BlockPos(x, y, z), Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, y == 63 ? surfaceLevel : 0));
        for (int x = 1; x <= 8; x++) for (int z = -3; z <= 3; z++) for (int y = 64; y < 63 + bankUp; y++) c.level.blocks.put(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
        Swimmer p = new Swimmer(c.level);
        p.setPos(-1.5, 62.5, 0.5);
        p.setYRot(-90f);
        for (int t = 0; t < 200; t++) { p.step(); if (p.getX() > 1.31 && p.onGround()) return t; }
        return -1;
    }

    @Test void aBankOneUpIsClimbed() {
        for (int depth = 2; depth <= 4; depth++) for (int level = 0; level <= 3; level++) assertTrue(ticksToGetOut(depth, level, 1) > 0, depth + " deep, surface level " + level);
    }

    @Test void aBankTwoUpIsNot() { assertEquals(-1, ticksToGetOut(3, 0, 2)); }
}
