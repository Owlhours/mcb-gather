package mcbc.gather;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;

/**
 * Where lava pools and water are, singleplayer only: loads the chunks round the player on the integrated server and reads
 * them there, as {@link TreeScan} does for trunks (a headless client sees 2 chunks). A pool is source cells of one level
 * next to each other with air over them, so that a player can get at them from above or beside.
 *
 * <p>Without an integrated server {@link #find} gives an empty list.
 */
public final class FluidScan {
    private FluidScan() { }

    /** Chunks out to this many blocks (about 490 of them), so many at a time. */
    static final int RADIUS = 200, MAX_CHUNKS = 500, IN_FLIGHT = 6;

    /** {@code cells}: the open source cells at {@code y} in the chunks read so far, the nearest first. {@code sky}: nothing over it. */
    public record Pool(List<BlockPos> cells, int y, boolean sky, int dist, int dy) {
        /** A cave pool counts farther: the way there has to be dug. */
        double score() { return (dist + 2.0 * dy) * (sky ? 1.0 : 1.5); }
        BlockPos at() { return cells.get(0); }
        @Override public String toString() { return at().toShortString() + " (" + cells.size() + (sky ? " open to the sky" : " in a cave") + ", " + dist + " blocks, " + dy + " up or down)"; }
    }

    /**
     * Pools of lava (or water) with at least {@code size} open source cells, best first, none with a cell where
     * {@code keepOut} says so. {@code enough}: stop looking farther out once that many are found.
     */
    public static CompletableFuture<List<Pool>> find(Minecraft mc, boolean lava, BlockPos from, int size, int enough, Predicate<BlockPos> keepOut) {
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.level == null) return CompletableFuture.completedFuture(List.of());
        ServerLevel level = server.getLevel(mc.level.dimension());
        if (level == null) return CompletableFuture.completedFuture(List.of());
        Search s = new Search(server, level, lava, from, size, enough, keepOut, TreeScan.chunks(from, RADIUS, null));
        server.execute(s::pump);
        return s.done;
    }

    private static final class Search {
        final MinecraftServer server;
        final ServerLevel level;
        final boolean lava;
        final BlockPos from;
        final int size, enough;
        final Predicate<BlockPos> keepOut;
        final List<ChunkPos> todo;
        /** Open source cells, and whether the sky is over them. */
        final Map<BlockPos, Boolean> cells = new HashMap<>();
        final CompletableFuture<List<Pool>> done = new CompletableFuture<>();
        final long started = System.nanoTime();
        int next, inFlight, loaded;

        Search(MinecraftServer server, ServerLevel level, boolean lava, BlockPos from, int size, int enough, Predicate<BlockPos> keepOut, List<ChunkPos> todo) {
            this.server = server; this.level = level; this.lava = lava; this.from = from; this.size = size; this.enough = enough; this.keepOut = keepOut; this.todo = todo;
        }

        /** Server thread. */
        void pump() {
            if (done.isDone()) return;
            try {
                while (inFlight < IN_FLIGHT && !stop()) {
                    ChunkPos cp = todo.get(next++);
                    loaded++;
                    LevelChunk now = level.getChunkSource().getChunkNow(cp.x(), cp.z());
                    if (now != null) { read(now); continue; }
                    inFlight++;
                    CompletableFuture<?> f;
                    try {
                        f = level.getChunkSource().addTicketAndLoadWithRadius(TicketType.PLAYER_SPAWN, cp, 0);
                    } catch (RuntimeException e) { inFlight--; continue; }
                    f.whenComplete((r, e) -> server.execute(() -> {
                        inFlight--;
                        LevelChunk c = e == null ? level.getChunkSource().getChunkNow(cp.x(), cp.z()) : null;
                        if (c != null) read(c);
                        pump();
                    }));
                }
                if (inFlight == 0 && stop()) finish();
            } catch (RuntimeException e) { done.completeExceptionally(e); }
        }

        boolean stop() {
            if (next >= todo.size() || loaded >= MAX_CHUNKS || System.nanoTime() - started > 60_000_000_000L) return true;
            if (!lava && loaded >= 49 && !cells.isEmpty()) return true;   // (water: the first will do, and grouping a whole sea takes long)
            // every ring of chunks or so: are there enough, and nearer than what is still to come?
            if (loaded % 16 != 0) return false;
            List<Pool> l = pools();
            if (l.size() < enough) return false;
            ChunkPos n = todo.get(next);
            double nd = Math.hypot(n.getMiddleBlockX() - from.getX(), n.getMiddleBlockZ() - from.getZ()) - 12;
            return nd > l.get(enough - 1).score();
        }

        void finish() {
            List<Pool> l = pools();
            mcbc.McbcMod.LOG.info("[mcbc] fluidscan ({}): {} chunks read, {} pools, {} ms", lava ? "lava" : "water", loaded, l.size(), (System.nanoTime() - started) / 1_000_000);
            done.complete(l.size() > 16 ? List.copyOf(l.subList(0, 16)) : l);
        }

        void read(LevelChunk c) {
            ChunkPos cp = c.getPos();
            LevelChunkSection[] sections = c.getSections();
            for (int i = 0; i < sections.length; i++) {
                LevelChunkSection s = sections[i];
                if (s.hasOnlyAir() || !s.maybeHas(b -> wanted(b.getFluidState()))) continue;
                int y0 = c.getSectionYFromSectionIndex(i) << 4;
                for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    if (!wanted(s.getBlockState(x, y, z).getFluidState())) continue;
                    BlockPos q = new BlockPos(cp.getMinBlockX() + x, y0 + y, cp.getMinBlockZ() + z);
                    BlockState up = c.getBlockState(q.above());
                    if (up.isAir()) cells.put(q, c.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) <= q.getY());
                }
            }
        }

        boolean wanted(FluidState f) { return f.isSource() && f.is(lava ? FluidTags.LAVA : FluidTags.WATER); }

        /** The cells as pools, best first. */
        List<Pool> pools() {
            List<Pool> out = new ArrayList<>();
            Set<BlockPos> seen = new HashSet<>();
            for (BlockPos s : cells.keySet()) {
                if (!seen.add(s)) continue;
                List<BlockPos> l = new ArrayList<>();
                ArrayDeque<BlockPos> q = new ArrayDeque<>(List.of(s));
                boolean sky = false, kept = false;
                while (!q.isEmpty()) {
                    BlockPos a = q.poll();
                    l.add(a);
                    sky |= cells.get(a);
                    kept |= keepOut != null && keepOut.test(a);
                    for (BlockPos n : new BlockPos[] {a.north(), a.south(), a.east(), a.west()}) if (cells.containsKey(n) && seen.add(n)) q.add(n);
                }
                if (l.size() < size || kept) continue;
                l.sort(Comparator.comparingDouble(a -> a.distSqr(from)));
                if (l.size() > 200) l = l.subList(0, 200);
                BlockPos n = l.get(0);
                out.add(new Pool(List.copyOf(l), n.getY(), sky, (int) Math.hypot(n.getX() - from.getX(), n.getZ() - from.getZ()), Math.abs(n.getY() - from.getY())));
            }
            out.sort(Comparator.comparingDouble(Pool::score));
            return out;
        }
    }
}
