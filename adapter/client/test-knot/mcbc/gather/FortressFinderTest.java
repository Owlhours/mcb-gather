package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import mcbc.TestWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.structures.NetherFortressPieces;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Fortresses and their spawners from the seed: against numbers worked out apart, and the spawner's cell against the game's own reckoning of it. */
class FortressFinderTest {
    @BeforeAll static void game() { TestWorld.fresh(new BlockPos(8, 80, 8)); }

    /** Middle of the nearest fortress's start chunk from 0 0 (worked out apart from this class). */
    static final long[][] NEAREST = {{10004, -136, 72}, {10008, -72, -216}, {10011, -248, 248}, {10030, -216, -200}, {10033, 264, -296}};

    @Test void theNearestOne() {
        for (long[] n : NEAREST) {
            var f = FortressFinder.fortresses(n[0], BlockPos.ZERO, 600, false).get(0);
            assertEquals(n[1] + " " + n[2], (f.start().getMinBlockX() + 8) + " " + (f.start().getMinBlockZ() + 8), "seed " + n[0]);
        }
    }

    /** The same layout made by hand, step for step as the game's generatePieces, and each spawner where the game's piece would put it. */
    @Test void theSpawnersAreWhereThePiecesPutThem() throws Exception {
        var at = StructurePiece.class.getDeclaredMethod("getWorldPos", int.class, int.class, int.class);
        at.setAccessible(true);
        int all = 0, with = 0;
        java.util.Set<Object> ways = new java.util.HashSet<>();
        for (long seed = 20000; seed < 20040; seed++) for (var f : FortressFinder.fortresses(seed, BlockPos.ZERO, 500, false)) {
            WorldgenRandom r = new WorldgenRandom(new LegacyRandomSource(0L));
            r.setLargeFeatureSeed(seed, f.start().x(), f.start().z());
            var b = new StructurePiecesBuilder();
            var s = new NetherFortressPieces.StartPiece(r, f.start().getBlockX(2), f.start().getBlockZ(2));
            b.addPiece(s);
            s.addChildren(s, b, r);
            while (!s.pendingChildren.isEmpty()) s.pendingChildren.remove(r.nextInt(s.pendingChildren.size())).addChildren(s, b, r);
            b.moveInsideHeights(r, 48, 70);
            List<BlockPos> want = new ArrayList<>();
            for (StructurePiece p : b.build().pieces()) if (p instanceof NetherFortressPieces.MonsterThrone) { want.add(((BlockPos) at.invoke(p, 3, 5, 5)).immutable()); ways.add(p.getOrientation()); }
            assertEquals(new java.util.HashSet<>(want), new java.util.HashSet<>(f.spawners()), "seed " + seed + " " + f.start());
            for (BlockPos q : f.spawners()) assertTrue(f.box().isInside(q));
            all++;
            if (!want.isEmpty()) with++;
        }
        assertEquals(4, ways.size(), "every way round was tried");
        System.out.println("fortresses " + all + ", with a spawner " + with);
        for (long[] n : NEAREST) {
            var f = FortressFinder.fortresses(n[0], BlockPos.ZERO, 900, true).get(0);
            System.out.println("seed " + n[0] + ": spawners " + f.spawners() + ", " + (int) Math.hypot(f.spawners().get(0).getX(), f.spawners().get(0).getZ()) + " from 0 0");
        }
    }

    @Test void onlyWhatIsInRangeNearestFirst() {
        // far from 0 0 as well: 10.8 places in such a circle on average, two in five of them fortresses
        java.util.Random r = new java.util.Random(1);
        int forts = 0, basts = 0;
        for (int i = 0; i < 400; i++) {
            BlockPos at = new BlockPos(r.nextInt(200_000) - 100_000, 70, r.nextInt(200_000) - 100_000);
            forts += FortressFinder.fortresses(i, at, 800, false).size();
            basts += FortressFinder.bastions(i, at, 800).size();
        }
        System.out.println("400 circles of 800: fortresses " + forts + ", bastions " + basts);
        assertEquals(10.8, (forts + basts) / 400.0, 0.4);
        assertEquals(0.4, forts / (double) (forts + basts), 0.03);
        BlockPos from = new BlockPos(-1000, 70, 700);
        double last = 0;
        var fs = FortressFinder.fortresses(10004, from, 1500, false);
        assertTrue(fs.size() > 1, "" + fs.size());
        for (var f : fs) { double d = FortressFinder.dist(f.start(), from); assertTrue(d >= last && d <= 1500); last = d; }
        var bs = FortressFinder.bastions(10004, from, 1500);
        assertTrue(bs.size() > 1 && bs.stream().noneMatch(b -> fs.stream().anyMatch(f -> f.start().equals(b))));
        for (var f : FortressFinder.fortresses(10004, from, 1500, true)) assertTrue(!f.spawners().isEmpty());
    }
}
