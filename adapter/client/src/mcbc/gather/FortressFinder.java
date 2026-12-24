package mcbc.gather;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import net.minecraft.world.level.levelgen.structure.structures.NetherFortressPieces;
import net.minecraft.world.level.levelgen.structure.structures.NetherFortressStructure;

/**
 * Where the Nether's fortresses, their blaze spawners and the bastions are, from the seed alone: no chunk is made or loaded. One place in every
 * 27 x 27 chunks, a fortress two times in five, else a bastion (the game's structure set "nether_complexes"). The fortress itself is laid out
 * by the game's own code, which asks nothing of the world for it.
 *
 * <p>Not known here: the biome. A bastion can't stand in basalt deltas and the game puts a fortress there instead: such a one is
 * missing from the list (and is given as a bastion). A world whose data packs change this set is not covered.
 */
public final class FortressFinder {
    private FortressFinder() { }

    private static final int SPACING = 27;
    private static final RandomSpreadStructurePlacement GRID = new RandomSpreadStructurePlacement(SPACING, 4, RandomSpreadType.LINEAR, 30084232);

    /** {@code spawners}: the blaze spawners (none to two), the nearest to where was asked from first. Nether coordinates. */
    public record Fortress(ChunkPos start, BoundingBox box, List<BlockPos> spawners) { }

    /** Every fortress starting within {@code range} blocks (level distance), the nearest first; with {@code spawner} only those that have one. */
    public static List<Fortress> fortresses(long seed, BlockPos from, int range, boolean spawner) {
        List<Fortress> out = new ArrayList<>();
        for (ChunkPos c : starts(seed, from, range, true)) {
            Fortress f = layOut(seed, c, from);
            if (!spawner || !f.spawners().isEmpty()) out.add(f);
        }
        return out;
    }

    /** The chunks where bastions start, the nearest first: to keep away from. */
    public static List<ChunkPos> bastions(long seed, BlockPos from, int range) { return starts(seed, from, range, false); }

    private static List<ChunkPos> starts(long seed, BlockPos from, int range, boolean fortress) {
        List<ChunkPos> out = new ArrayList<>();
        int r = (range >> 4) + SPACING, cx = from.getX() >> 4, cz = from.getZ() >> 4;
        for (int gx = Math.floorDiv(cx - r, SPACING); gx <= Math.floorDiv(cx + r, SPACING); gx++)
            for (int gz = Math.floorDiv(cz - r, SPACING); gz <= Math.floorDiv(cz + r, SPACING); gz++) {
                ChunkPos c = GRID.getPotentialStructureChunk(seed, gx * SPACING, gz * SPACING);
                if (dist(c, from) > range) continue;
                WorldgenRandom pick = new WorldgenRandom(new LegacyRandomSource(0L));
                pick.setLargeFeatureSeed(seed, c.x(), c.z());
                if (pick.nextInt(5) < 2 == fortress) out.add(c);
            }
        out.sort(Comparator.comparingDouble(c -> dist(c, from)));
        return out;
    }

    static double dist(ChunkPos c, BlockPos from) { return Math.hypot(c.getMinBlockX() + 8 - from.getX(), c.getMinBlockZ() + 8 - from.getZ()); }

    private static Fortress layOut(long seed, ChunkPos start, BlockPos from) {
        // (only the random numbers and the chunk are asked for: the rest of the context is the world, which a fortress does not look at)
        var ctx = new Structure.GenerationContext(null, null, null, null, null, seed, start, null, b -> true);
        var pieces = new NetherFortressStructure(new Structure.StructureSettings(HolderSet.empty())).findGenerationPoint(ctx).orElseThrow().getPiecesBuilder().build();
        List<BlockPos> sp = new ArrayList<>();
        for (StructurePiece p : pieces.pieces()) if (p instanceof NetherFortressPieces.MonsterThrone) sp.add(spawner(p));
        sp.sort(Comparator.comparingDouble(b -> Math.hypot(b.getX() - from.getX(), b.getZ() - from.getZ())));
        return new Fortress(start, pieces.calculateBoundingBox(), sp);
    }

    /** Cell 3, 5, 5 of the spawner's platform, turned the way the piece is. */
    private static BlockPos spawner(StructurePiece p) {
        BoundingBox b = p.getBoundingBox();
        int y = b.minY() + 5;
        return switch (p.getOrientation()) {
            case NORTH -> new BlockPos(b.minX() + 3, y, b.maxZ() - 5);
            case SOUTH -> new BlockPos(b.minX() + 3, y, b.minZ() + 5);
            case WEST -> new BlockPos(b.maxX() - 5, y, b.minZ() + 3);
            default -> new BlockPos(b.minX() + 5, y, b.minZ() + 3);
        };
    }
}
