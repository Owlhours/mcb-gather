package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.client.KeyMapping;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The block put down for stripping: where it may go, and that it is taken back when its step is not running. */
class StripYardTest {
    static final BlockPos AT = new BlockPos(8, 64, 8), LOG = AT.offset(2, 0, 0);

    @BeforeAll
    static void server() { TestServer.get(); }

    @AfterEach
    void forget() { StripYard.placed = null; GatherRun.current = null; AimFree.digTarget = null; }

    private static GatherWorld world() {
        GatherWorld w = new GatherWorld(AT);
        for (String k : new String[] {"keyAttack", "keyUse"}) TestClient.set(w.mc.options, k, TestClient.blank(KeyMapping.class));
        TestClient.set(w.mc, "gui", TestClient.blank(net.minecraft.client.gui.Gui.class));   // (no screen open)
        for (BlockPos q : BlockPos.betweenClosed(AT.offset(-4, -1, -4), AT.offset(4, -1, 4))) w.block(q.immutable(), Blocks.GRASS_BLOCK);
        return w;
    }

    private static void down(GatherWorld w) {
        w.block(LOG, Blocks.OAK_LOG);
        StripYard.placing(w.mc, LOG, Blocks.OAK_LOG, Blocks.STRIPPED_OAK_LOG);
    }

    @Test
    void aBlockLeftByAStoppedRunIsBrokenAndThenForgotten() {
        GatherWorld w = world();
        down(w);
        GatherRun.tick(w.mc);
        assertEquals(LOG, AimFree.ON ? AimFree.digTarget : w.hands.breaking);
        AimFree.apply(w.mc);   // (no run at all: the attack is held on it all the same)
        if (AimFree.ON) assertTrue(AimFree.holding(), "the attack is not held on the block");
        w.block(LOG, Blocks.AIR);
        GatherRun.tick(w.mc);
        assertNull(StripYard.placed);
    }

    @Test
    void aPausedRunTakesItBackToo() {
        GatherWorld w = world();
        GatherRun.current = w.run(null, 0);
        GatherRun.current.state = GatherRun.State.PAUSED;
        down(w);
        GatherRun.tick(w.mc);
        assertEquals(LOG, AimFree.ON ? AimFree.digTarget : w.hands.breaking);
    }

    @Test
    void theSpotIsNeverAgainstAPlayersBlockOrByTheBase() {
        GatherWorld w = world();
        GatherRun away = new GatherRun("test", new mcb.schem.Schem(1, 1, 1, new char[1]), AT.offset(100, 0, 0), AT, java.util.Map.of(), new java.util.LinkedHashMap<>(), null, null);
        assertNotNull(StripYard.spot(w.mc, away));
        for (BlockPos q : BlockPos.betweenClosed(AT.offset(-4, 0, -4), AT.offset(4, 0, 4)))
            if ((q.getX() + q.getZ()) % 2 == 0 && !q.equals(AT)) w.block(q.immutable(), Blocks.OAK_PLANKS);
        assertNull(StripYard.spot(w.mc, away), "every free cell has planks against it");
    }
}
