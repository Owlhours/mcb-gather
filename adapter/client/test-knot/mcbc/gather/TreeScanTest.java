package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import org.junit.jupiter.api.Test;

/** The trunks the scan reads out of the world: the game's own trees, grown on a flat world without water. */
class TreeScanTest {
    /** Where the grass's top is (the lowest log of a tree is here). */
    private static int ground(ServerLevel l, int x, int z) {
        l.getChunk(x >> 4, z >> 4);
        return l.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
    }

    /** Grows the game's tree with its trunk at x z; where its foot is. */
    private static BlockPos grow(ResourceKey<ConfiguredFeature<?, ?>> tree, int x, int z, long random) {
        ServerLevel l = TestServer.level();
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) l.getChunk((x >> 4) + dx, (z >> 4) + dz);
        BlockPos at = new BlockPos(x, ground(l, x, z), z);
        var f = l.registryAccess().lookupOrThrow(Registries.CONFIGURED_FEATURE).getOrThrow(tree).value();
        assertTrue(f.place(l, l.getChunkSource().getGenerator(), RandomSource.create(random), at), "the tree grew");
        return at;
    }

    /** The trunks found from {@code at}, those within 22 blocks of it. */
    private static List<TreeScan.Trunk> scan(Minecraft mc, Block log, BlockPos at) {
        var f = TreeScan.find(mc, List.of(log), at, Set.of(), q -> Math.abs(q.getX() - at.getX()) > 22 || Math.abs(q.getZ() - at.getZ()) > 22);
        TestServer.get().managedBlock(f::isDone);
        return f.join();
    }

    @Test
    void branchesWithVinesUnderThemAreNoTrunks() {
        Minecraft mc = TestClient.install(true);
        BlockPos at = grow(TreeFeatures.MEGA_JUNGLE_TREE, 1000, 1000, 1);
        List<TreeScan.Trunk> found = scan(mc, Blocks.JUNGLE_LOG, at);
        assertFalse(found.isEmpty());
        for (TreeScan.Trunk t : found) assertEquals(at.getY(), t.pos().getY(), t + " stands on " + TestServer.level().getBlockState(t.pos().below()).getBlock());
    }

    @Test
    void branchesWithHangingMossUnderThemAreNoTrunks() {
        Minecraft mc = TestClient.install(true);
        BlockPos at = grow(TreeFeatures.PALE_OAK, 1100, 1000, 1);
        List<TreeScan.Trunk> found = scan(mc, Blocks.PALE_OAK_LOG, at);
        assertFalse(found.isEmpty());
        for (TreeScan.Trunk t : found) assertEquals(at.getY(), t.pos().getY(), t + " stands on " + TestServer.level().getBlockState(t.pos().below()).getBlock());
    }

    /** (-Dmcbc.webs) Webs deep in the rock are found, one place a chunk; under the sea they are left out (seen: 20 dives, no web). */
    @Test
    void websAreFoundUnderLandAndNotUnderWater() {
        Minecraft mc = TestClient.install(true);
        ServerLevel l = TestServer.level();
        BlockPos at = new BlockPos(1304, ground(l, 1304, 1000), 1000), web = at.below(3);
        l.setBlock(web, Blocks.COBWEB.defaultBlockState(), 2);
        l.setBlock(web.east(), Blocks.COBWEB.defaultBlockState(), 2);
        assertTrue(TreeScan.available(mc, List.of(Blocks.COBWEB)));
        List<TreeScan.Trunk> found = scan(mc, Blocks.COBWEB, at);
        assertEquals(1, found.size(), found.toString());
        assertEquals(web, found.get(0).pos());
        for (int dx = 0; dx <= 1; dx++) l.setBlock(at.offset(dx, 1, 0), Blocks.WATER.defaultBlockState(), 2);
        assertTrue(scan(mc, Blocks.COBWEB, at).isEmpty());
    }

    /** (-Dmcbc.hay) Bales under a roof are found, one place a chunk. */
    @Test
    void hayIsFoundUnderARoof() {
        Minecraft mc = TestClient.install(true);
        ServerLevel l = TestServer.level();
        BlockPos at = new BlockPos(1304, ground(l, 1304, 1104), 1104);
        l.setBlock(at, Blocks.HAY_BLOCK.defaultBlockState(), 2);
        l.setBlock(at.above(), Blocks.HAY_BLOCK.defaultBlockState(), 2);
        l.setBlock(at.above(4), Blocks.OAK_PLANKS.defaultBlockState(), 2);
        assertTrue(TreeScan.available(mc, List.of(Blocks.HAY_BLOCK)));
        List<TreeScan.Trunk> found = scan(mc, Blocks.HAY_BLOCK, at);
        assertEquals(1, found.size(), found.toString());
        assertEquals(at, found.get(0).pos());
    }

    @Test
    void chunksOfVillagesComeFirst() {
        List<net.minecraft.world.level.ChunkPos> l = TreeScan.chunks(new BlockPos(0, 64, 0), 320, null);
        int all = l.size(), n = TreeScan.villagesFirst(l, List.of(new int[] {12, 0}));
        assertEquals(13 * 13, n);
        assertEquals(all, l.size());
        assertEquals(6, l.get(0).x());   // (the nearest of them)
        assertEquals(0, l.get(n).x());
    }

    /** (a log hanging in the air over a vine: the least of it) */
    @Test
    void aLogOverAVineHangsInTheAir() {
        Minecraft mc = TestClient.install(true);
        ServerLevel l = TestServer.level();
        BlockPos at = new BlockPos(1200, ground(l, 1200, 1000), 1000);
        l.setBlock(at.above(6), Blocks.JUNGLE_LOG.defaultBlockState(), 2);
        l.setBlock(at.above(5), Blocks.VINE.defaultBlockState().setValue(VineBlock.UP, true), 2);
        assertEquals(List.of(), scan(mc, Blocks.JUNGLE_LOG, at));
    }

    /** (moss carpets lie on a mangrove's roots, vines hang all about it; a fallen tree lies on the grass) */
    @Test
    void mangrovesAndFallenTreesAreStillFound() {
        Minecraft mc = TestClient.install(true);
        for (int i = 0; i < 8; i++) {
            assertFalse(scan(mc, Blocks.MANGROVE_LOG, grow(TreeFeatures.MANGROVE, 1300 + 64 * i, 1000, i)).isEmpty(), "mangrove " + i);
            assertFalse(scan(mc, Blocks.OAK_LOG, grow(TreeFeatures.FALLEN_OAK_TREE, 1300 + 64 * i, 1100, i)).isEmpty(), "fallen oak " + i);
        }
    }

    /** A jungle bush: one log with leaves on all four sides, on dry land. */
    @Test
    void aBushOnDryLandIsNotInWater() {
        Minecraft mc = TestClient.install(true);
        BlockPos at = grow(TreeFeatures.JUNGLE_BUSH, 1000, 1200, 1);
        List<TreeScan.Trunk> found = scan(mc, Blocks.JUNGLE_LOG, at);
        assertEquals(1, found.size());
        assertFalse(found.get(0).wet(), found.get(0).toString());
    }

    @Test
    void aTrunkStandingInWaterIs() {
        Minecraft mc = TestClient.install(true);
        ServerLevel l = TestServer.level();
        BlockPos at = new BlockPos(1100, ground(l, 1100, 1200), 1200);
        for (BlockPos q : BlockPos.betweenClosed(at.offset(-3, 0, -3), at.offset(3, 1, 3))) l.setBlock(q, Blocks.WATER.defaultBlockState(), 2);
        for (int y = 0; y < 6; y++) l.setBlock(at.above(y), Blocks.OAK_LOG.defaultBlockState(), 2);
        List<TreeScan.Trunk> found = scan(mc, Blocks.OAK_LOG, at);
        assertEquals(1, found.size());
        assertTrue(found.get(0).wet());
    }

    /** The scan reads the overworld: in the nether its trunks are at places that are not where the player walks. */
    @Test
    void notInTheNether() {
        Minecraft mc = TestClient.install(true);
        assertTrue(TreeScan.available(mc, List.of(Blocks.OAK_LOG)));
        TestClient.set(mc.level, "dimension", Level.NETHER);
        assertFalse(TreeScan.available(mc, List.of(Blocks.OAK_LOG)));
    }
}
