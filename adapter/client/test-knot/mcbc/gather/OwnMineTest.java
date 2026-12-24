package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The own miner on the real client classes. Runs with -Dmcbc.ownMine=tunnel (tools/test-client-knot.sh gives it a JVM of its own). */
class OwnMineTest {
    @BeforeAll
    static void server() { TestServer.get(); mcb.mc.BlockFacts.install(); }

    @AfterEach
    void off() { OwnMine.cancel(); OwnWalk.cancel(); }

    /** The player on dirt, 12 to each side and 6 deep. */
    private static GatherWorld ground() {
        GatherWorld w = new GatherWorld(new BlockPos(0, 64, 0));
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) for (int y = 58; y <= 63; y++) w.block(new BlockPos(x, y, z), Blocks.DIRT);
        w.player.setOnGround(true);
        TestClient.set(w.mc.options, "keyAttack", TestClient.blank(net.minecraft.client.KeyMapping.class));
        return w;
    }

    private static Object state() { return TestClient.get(blankMine(), "s"); }
    private static OwnMine blankMine() { return TestClient.blank(OwnMine.class); }

    /** Stones beside the feet that no shaft and no staircase gets to must not stand in the way of a staircase to another one. */
    @Test
    void aShaftThatDoesNotHoldDoesNotHideTheStaircase() {
        assertTrue(OwnMine.TUNNEL && !OwnWalk.ON, "run with -Dmcbc.ownMine=tunnel -Dmcbc.ownWalk=off");
        GatherWorld w = ground();
        for (int x = -2; x <= 0; x++) for (int z = -2; z <= 2; z++) for (int y = 60; y <= 62; y++) w.block(new BlockPos(x, y, z), Blocks.OAK_PLANKS);
        for (int[] c : new int[][] {{-1, -1}, {-1, 0}, {-1, 1}}) w.block(new BlockPos(c[0], 61, c[1]), Blocks.STONE);   // (walled in by planks, which are not dug; so is the way straight down)
        w.block(new BlockPos(3, 62, 0), Blocks.STONE);
        OwnMine.start(List.<Block>of(Blocks.STONE), Set.of());
        for (int k = 0; k < 5; k++) OwnMine.tick(w.mc);
        assertEquals("TUNNEL", state().toString(), "a staircase to the stone 3 off, at the first look");
    }

    /** The same client in another world: the miner's search reads that one, not the one it was made in. */
    @Test
    void afterAChangeOfWorldItSeesTheNewOne() {
        GatherWorld a = ground();
        a.block(new BlockPos(4, 64, 0), Blocks.STONE);
        int stone = Block.getId(Blocks.STONE.defaultBlockState());
        assertNotNull(OwnWalk.minePlan(a.mc).find(0, 64, 0, id -> id == stone, null), "the stone of the first world");
        var client = a.mc;
        GatherWorld b = ground();
        client.level = b.mc.level;
        assertNull(OwnWalk.minePlan(client).find(0, 64, 0, id -> id == stone, null), "no stone in the second");
    }
}
