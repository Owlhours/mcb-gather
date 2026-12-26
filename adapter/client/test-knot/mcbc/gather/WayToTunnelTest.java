package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import baritone.api.BaritoneAPI;
import baritone.api.pathing.calc.IPath;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.movement.IMovement;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.calc.AStarPathFinder;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Movement;
import baritone.utils.BlockStateInterface;
import baritone.utils.pathing.Favoring;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import mcb.gather.PortalPlan;
import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Back to the tunnel of the closed shell, planned by the real Baritone: from the rock beside and under the landing. What the guard keeps
 * ({@link NetherWatch}) it must not want to dig, or it stands there and digs at it for ever (seen: 5 minutes at
 * landing -1 -2 0, then the run was over).
 */
class WayToTunnelTest {
    static final PortalPlan PLAN = new PortalPlan(9, 79, 5, true);
    static final BlockPos LANDING = NetherGatherTest.pos(PLAN.landing(1, 1));

    GatherWorld w;
    GatherBaritone.Saved saved;

    @BeforeAll static void once() { TestServer.get(); }

    /** The shell with its plug in, in rock up to the floor (or over the head too: only what the shell cleared is open). */
    void world(boolean buried, Item... carried) {
        w = new GatherWorld(LANDING);
        TestClient.set(w.mc.level, "dimension", Level.NETHER);
        for (BlockPos q : BlockPos.betweenClosed(LANDING.offset(-12, -10, -12), LANDING.offset(12, buried ? 8 : -1, 12))) w.block(q, Blocks.NETHERRACK);
        for (var e : PortalPlan.last(PLAN.shellStages(1, 1, true)).entrySet())
            w.block(NetherGatherTest.pos(e.getKey()), switch (e.getValue()) { case AIR -> Blocks.AIR; case BLAST -> Blocks.COBBLESTONE; default -> Blocks.NETHERRACK; });
        for (PortalPlan.Cell c : PLAN.frameBox()) w.block(NetherGatherTest.pos(c), PLAN.portalCells().contains(c) ? Blocks.NETHER_PORTAL : Blocks.OBSIDIAN);
        w.player.getInventory().clearContent();
        for (int i = 0; i < carried.length; i++) w.player.getInventory().setItem(i, new ItemStack(carried[i], carried[i].getDefaultMaxStackSize()));
        // as NetherRun.start, goOut and toTunnel tell it
        var keep = List.of(Blocks.OBSIDIAN, Blocks.COBBLESTONE);
        saved = GatherBaritone.Saved.apply(keep);
        GatherBaritone.neverBreak(keep);
        GatherBaritone.avoidPortals(true);
        GatherBaritone.throwaway(List.of(Items.NETHERRACK, Items.DIRT));
        GatherBaritone.careful(true);
        GatherBaritone.inventory(true);
        GatherBaritone.rules(true, true);
        BaritoneAPI.getSettings().allowDownward.value = false;
        BaseGuard.set(new NetherWatch(PLAN, 1, 1, java.util.List.of(Items.QUARTZ)).guard);
    }

    @AfterEach void down() {
        BaseGuard.clear();
        GatherBaritone.careful(false);
        GatherBaritone.avoidPortals(false);
        if (saved != null) saved.restore();
        saved = null;
    }

    /** Stands in a hole two high at that cell; Baritone's way to the landing, or null. */
    IPath way(BlockPos from) {
        w.block(from, Blocks.AIR);
        w.block(from.above(), Blocks.AIR);
        w.put(from);
        w.player.setOnGround(true);
        var b = BaritoneAPI.getProvider().getPrimaryBaritone();
        var cc = new CalculationContext(b);
        var f = new AStarPathFinder(new BetterBlockPos(from), from.getX(), from.getY(), from.getZ(), new GoalBlock(LANDING), new Favoring(b.getPlayerContext(), null, cc), cc);
        return f.calculate(5000, 5000).getPath().orElse(null);
    }

    /** The cells it would dig on that way, as the world is now. */
    Set<BlockPos> digs(IPath p) {
        Set<BlockPos> s = new LinkedHashSet<>();
        for (IMovement m : p.movements()) {
            BlockPos a = m.getSrc(), z = m.getDest();
            for (int h = 0; h <= 2; h++) for (BlockPos q : new BlockPos[] {a.above(h), z.above(h)}) {
                boolean body = q.getX() == z.getX() && q.getZ() == z.getZ() && h <= 1 && q.getY() >= z.getY() && q.getY() <= z.getY() + 1;
                boolean over = z.getY() > a.getY() && q.equals(a.above(2));
                if ((body || over) && !w.mc.level.getBlockState(q).isAir()) s.add(q.immutable());
            }
        }
        return s;
    }

    String tell(IPath p) {
        List<String> l = new ArrayList<>();
        for (IMovement m : p.movements()) l.add(m.getClass().getSimpleName().replace("Movement", "") + " " + m.getDest().subtract(LANDING).toShortString());
        return String.join(" | ", l);
    }

    /** The place it stood at for five minutes: its first step was up through the floor of the landing. */
    @Test void fromWhereItWasStuck() {
        for (boolean buried : new boolean[] {false, true}) for (Item[] c : BAGS) {
            world(buried, c);
            fine(LANDING.offset(-1, -2, 0));
            down();
        }
    }

    /** And from every other cell round it and below. */
    @Test void fromAnywhereUnderTheLanding() {
        int n = 0;
        for (boolean buried : new boolean[] {false, true}) for (Item[] c : BAGS) for (int dy = -3; dy <= 0; dy++) for (int dx = -2; dx <= 1; dx++) for (int dz = -2; dz <= 2; dz++) {
            world(buried, c);
            BlockPos at = LANDING.offset(dx, dy, dz);
            if (!BaseGuard.wouldRefuse(at) && !BaseGuard.wouldRefuse(at.above())) { fine(at); n++; }
            down();
        }
        assertTrue(n > 200, "only " + n + " places tried");
    }

    /** A base's guard is not for the planner: as before. */
    @Test void aBaseIsNoCellGuard() {
        BaseGuard.set(new BaseGuard(0, 0, 20, 20, false, null, null));
        assertTrue(BaseGuard.wouldRefuse(new BlockPos(5, 80, 5)));
        assertFalse(BaseGuard.keepsCell(5, 80, 5));
    }

    static final Item[][] BAGS = {{Items.IRON_PICKAXE, Items.NETHERRACK}, {Items.IRON_PICKAXE}};

    void fine(BlockPos at) {
        IPath p = way(at);
        String from = "from " + at.subtract(LANDING).toShortString() + ": ";
        assertNotNull(p, from + "no way");
        assertEquals(LANDING, new BlockPos(p.getDest()), from + tell(p));
        for (BlockPos q : digs(p)) assertFalse(BaseGuard.wouldRefuse(q), from + tell(p) + "; it may not dig " + q.subtract(LANDING).toShortString());
    }
}
