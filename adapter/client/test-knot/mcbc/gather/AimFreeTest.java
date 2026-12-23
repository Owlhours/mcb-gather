package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.movements.MovementParkour;
import baritone.pathing.movement.movements.MovementTraverse;
import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Aim-free breaking: what counts as the block being broken, and for how long. */
class AimFreeTest {
    @BeforeAll
    static void server() { TestServer.get(); }

    @AfterEach
    void off() { GatherRun.current = null; AimFree.digTarget = null; }

    /** A world of dirt (never constructed). */
    static class Dirt extends ClientLevel {
        Dirt() { super(null, null, null, null, 0, 0, null, false, 0L, 0); }
        @Override public BlockState getBlockState(BlockPos p) { return Blocks.DIRT.defaultBlockState(); }
        @Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }
    }

    /** A gathering run under way, the player at 0.5 64 0.5. */
    private static Minecraft gathering() {
        Minecraft mc = TestClient.install(true);
        TestClient.set(mc, "level", TestClient.blank(Dirt.class));
        LocalPlayer p = TestClient.blank(LocalPlayer.class);
        TestClient.set(p, "position", new Vec3(0.5, 64, 0.5));
        TestClient.set(p, "blockPosition", new BlockPos(0, 64, 0));
        TestClient.set(p, "eyeHeight", 1.62f);
        TestClient.set(p, "attributes", new AttributeMap(Player.createAttributes().build()));
        TestClient.set(mc, "player", p);
        TestClient.set(mc, "gui", TestClient.blank(Gui.class));
        TestClient.set(mc, "gameMode", TestClient.blank(MultiPlayerGameMode.class));
        GatherRun run = TestClient.blank(GatherRun.class);
        run.state = GatherRun.State.RUNNING;
        GatherRun.current = run;
        return mc;
    }

    /**
     * The dig step names its block every tick. When it no longer does (the run was paused and goes on, or it runs from
     * lava, which drops the step), the attack is let go.
     */
    @Test
    void theAttackEndsWithTheDigStep() throws Exception {
        Minecraft mc = gathering();
        AimFree.digTarget = new BlockPos(1, 64, 0);
        AimFree.apply(mc);
        assertTrue(attackArg(mc, false), "digging");
        GatherRun.current.state = GatherRun.State.PAUSED;
        AimFree.apply(mc);
        assertFalse(attackArg(mc, false), "paused");
        GatherRun.current.state = GatherRun.State.RUNNING;
        AimFree.apply(mc);
        assertFalse(attackArg(mc, false), "resumed: no step asks for a break");
    }

    /** What a movement has to break is read from every kind of movement, also after a parkour jump was the first one seen. */
    @Test
    void aParkourJumpFirstDoesNotHideWhatLaterMovementsBreak() throws IllegalAccessException {
        BetterBlockPos[] cells = {new BetterBlockPos(1, 65, 0), new BetterBlockPos(1, 64, 0)};
        MovementTraverse walk = TestClient.blank(MovementTraverse.class);
        for (var f : baritone.pathing.movement.Movement.class.getDeclaredFields())
            if (f.getType() == BetterBlockPos[].class) TestClient.set(f.getDeclaringClass(), walk, f, cells);
        AimFree.Bar.toBreak(TestClient.blank(MovementParkour.class));
        // (not assertSame: a failure would print the positions, and that asks for a running Baritone)
        assertTrue(cells == AimFree.Bar.toBreak(walk), "the blocks the walk has to break");
    }

    /** What the game's own continueAttack(down) is given for a button that is up (GatherMinecraftMixin). */
    private static boolean attackArg(Minecraft mc, boolean down) throws Exception {
        for (var m : Minecraft.class.getDeclaredMethods()) if (m.getName().endsWith("mcbc$dig")) { m.setAccessible(true); return (boolean) m.invoke(mc, down); }
        throw new IllegalStateException("no such handler");
    }
}
