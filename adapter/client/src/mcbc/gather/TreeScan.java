package mcbc.gather;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Exact tree trunks, singleplayer only: the integrated server loads (or generates, as walking there would) the chunks
 * around the player whose biome grows the wanted log by the seed map, and reads the trunks out of them. Nothing here
 * depends on the client's render distance (a headless client sees 2 chunks), and the chunks are loaded without
 * simulation (no mobs, no ticking) on the server's own worldgen threads; only the reading of a loaded chunk is done
 * on the server thread, one chunk per task.
 *
 * <p>A trunk is a wanted log standing on something solid that is not a log or leaves (a branch hangs in the air, or over
 * a vine or hanging moss, a trunk does not). A trunk with water on all four sides at its foot is "wet" (swamp oaks, mangroves, an island across
 * a lake) and counts 3x farther, since Baritone gets stuck in water reaching it.
 *
 * <p>On a server (no integrated server) {@link #available} is false and gathering falls back to the biome-only
 * {@link SeedMap} and Baritone's own search, as before 0.9.7. {@code -Dmcbc.treescan=false} turns it off.
 */
public final class TreeScan {
    private TreeScan() { }

    public static volatile boolean enabled = !"false".equals(System.getProperty("mcbc.treescan"));

    /** Chunks out to this many blocks are looked at (biome-filtered when the seed map knows the world). */
    static final int RADIUS = 640, RADIUS_NO_BIOMES = 160;
    /** At most this many chunks loaded for one search, and this many at a time. */
    static final int MAX_CHUNKS = 600, IN_FLIGHT = 6;
    /** Enough trunks: stop once this many are found and the next chunk is well past the nearest. */
    static final int ENOUGH = 8;

    /**
     * One trunk: where its lowest log is, how far from where the search started (sideways), how far up or down, whether
     * its foot is in water. Score: distance + 2x the climb (a tree on a cliff 70 up is not 14 blocks away), wet 3x.
     */
    public record Trunk(BlockPos pos, int dist, int dy, boolean wet) {
        double score() { return (dist + 2.0 * dy) * (wet ? 3.0 : 1.0); }

        @Override public String toString() { return pos.toShortString() + " (" + dist + " blocks" + (wet ? ", in water" : "") + ")"; }
    }

    /** Whether trunks can be looked up in this game: singleplayer, in the overworld (the world looked at), and the blocks are logs. */
    public static boolean available(Minecraft mc, List<Block> blocks) {
        if (!enabled || mc.getSingleplayerServer() == null || !SeedMap.overworld(mc) || blocks.isEmpty()) return false;
        if (webs(blocks) || hay(blocks)) return true;
        for (Block b : blocks) if (!b.defaultBlockState().is(BlockTags.LOGS)) return false;
        return true;
    }

    /** (asked for only with -Dmcbc.webs=on) Cobwebs are looked up the same way: they hang in mineshafts, which no biome tells, so in every chunk out to {@link #RADIUS}. */
    static boolean webs(java.util.Collection<Block> blocks) {
        return blocks.size() == 1 && blocks.contains(net.minecraft.world.level.block.Blocks.COBWEB);
    }

    /** (unless -Dmcbc.hay=off) Hay bales: around the places where the seed allows a village, then in the nearest chunks. */
    static boolean hay(java.util.Collection<Block> blocks) {
        return blocks.size() == 1 && blocks.contains(net.minecraft.world.level.block.Blocks.HAY_BLOCK);
    }

    /** The chunks to look for hay in: those about {@code villages} (chunks {x, z}), nearest first, then the others of {@code all}. Returns how many the first are. */
    static int villagesFirst(List<ChunkPos> all, List<int[]> villages) {
        List<ChunkPos> first = new ArrayList<>(), rest = new ArrayList<>();
        for (ChunkPos c : all) {
            boolean in = false;
            for (int[] v : villages) if (Math.max(Math.abs(v[0] - c.x()), Math.abs(v[1] - c.z())) <= mcb.gather.Villages.REACH) { in = true; break; }
            (in ? first : rest).add(c);
        }
        all.clear();
        all.addAll(first);
        all.addAll(rest);
        return first.size();
    }

    /**
     * Trunks of any of these logs, best first (distance, wet ones 3x), at least 3 blocks apart, none in {@code skip}
     * (within 2 blocks) and none where {@code keepOut} says so (the base). Completes on the server thread; empty when
     * nothing was found within {@link #RADIUS}.
     */
    public static CompletableFuture<List<Trunk>> find(Minecraft mc, List<Block> blocks, BlockPos from, Set<BlockPos> skip, Predicate<BlockPos> keepOut) {
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null) return CompletableFuture.completedFuture(List.of());
        ServerLevel level = server.overworld();
        Set<Block> want = new HashSet<>(blocks);
        List<String> ids = new ArrayList<>();
        for (Block b : blocks) ids.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath());
        Predicate<int[]> grows = SeedMap.biomeFilter(mc, ids);   // null = no biome knowledge: every chunk, smaller radius
        int radius = grows == null && !webs(blocks) && !hay(blocks) ? RADIUS_NO_BIOMES : RADIUS;
        Set<BlockPos> skipCopy = new HashSet<>(skip);
        // the candidate chunks, nearest first (biome sampling off the client thread)
        return mcbc.StepHold.track(CompletableFuture.supplyAsync(() -> {
                List<ChunkPos> list = chunks(from, radius, grows);
                int first = 0;
                if (hay(blocks)) {
                    List<int[]> places = new ArrayList<>(SeedMap.villages(mc, from.getX(), from.getZ(), radius));
                    if (!places.isEmpty()) places.add(new int[] {from.getX() >> 4, from.getZ() >> 4});   // (what stands about the player, whatever the seed says)
                    first = villagesFirst(list, places);
                }
                return new Search(server, level, want, from, skipCopy, keepOut, list, first);
            }, SeedMap.POOL).thenCompose(Search::start));
    }

    /** Chunk positions out to radius blocks, nearest first; with a biome filter only chunks where a sample grows it. */
    static List<ChunkPos> chunks(BlockPos from, int radius, Predicate<int[]> grows) {
        int cx0 = from.getX() >> 4, cz0 = from.getZ() >> 4, rc = radius >> 4;
        List<long[]> out = new ArrayList<>();
        for (int dx = -rc; dx <= rc; dx++) for (int dz = -rc; dz <= rc; dz++) {
            long d2 = (long) dx * dx + (long) dz * dz;
            if (d2 > (long) rc * rc) continue;
            int cx = cx0 + dx, cz = cz0 + dz;
            // chunks next to the player always (the trees it stands among); farther ones by their biome
            if (grows != null && d2 > 2) {
                boolean any = false;
                for (int[] o : new int[][] {{8, 8}, {2, 2}, {14, 14}}) {
                    if (grows.test(new int[] {(cx << 4) + o[0], (cz << 4) + o[1]})) { any = true; break; }
                }
                if (!any) continue;
            }
            out.add(new long[] {d2, cx, cz});
        }
        out.sort(Comparator.comparingLong(a -> a[0]));
        List<ChunkPos> res = new ArrayList<>();
        for (long[] a : out) res.add(new ChunkPos((int) a[1], (int) a[2]));
        return res;
    }

    /** One search: loads chunks a few at a time, reads each on the server thread, stops when it has enough. */
    private static final class Search {
        final MinecraftServer server;
        final ServerLevel level;
        final Set<Block> want;
        final BlockPos from;
        final Set<BlockPos> skip;
        final Predicate<BlockPos> keepOut;
        final List<ChunkPos> todo;
        final List<Trunk> found = new ArrayList<>();
        final CompletableFuture<List<Trunk>> done = new CompletableFuture<>();
        /** (hay) So many of {@link #todo} lie about places where a village may be. */
        final int first;
        int next, inFlight, loaded;
        final long started = System.nanoTime();

        Search(MinecraftServer server, ServerLevel level, Set<Block> want, BlockPos from, Set<BlockPos> skip, Predicate<BlockPos> keepOut, List<ChunkPos> todo, int first) {
            this.first = first;
            this.server = server; this.level = level; this.want = want; this.from = from; this.skip = skip; this.keepOut = keepOut; this.todo = todo;
        }

        CompletableFuture<List<Trunk>> start() {
            server.execute(this::pump);
            return done;
        }

        /** Server thread: start loads up to IN_FLIGHT while more chunks are worth reading; finish when all are in. */
        void pump() {
            if (done.isDone()) return;
            while (inFlight < IN_FLIGHT && !enough()) {
                ChunkPos cp = todo.get(next++);
                loaded++;
                LevelChunk now = level.getChunkSource().getChunkNow(cp.x(), cp.z());
                if (now != null) { read(now); continue; }
                inFlight++;
                CompletableFuture<?> f;
                try {
                    f = level.getChunkSource().addTicketAndLoadWithRadius(TicketType.PLAYER_SPAWN, cp, 0);
                } catch (RuntimeException e) {
                    inFlight--;
                    continue;
                }
                f.whenComplete((r, e) -> server.execute(() -> {
                    inFlight--;
                    if (e == null) {
                        LevelChunk c = level.getChunkSource().getChunkNow(cp.x(), cp.z());
                        if (c != null) read(c);
                    }
                    pump();
                }));
            }
            if (inFlight == 0 && enough()) finish();
        }

        /** No more chunks to start: none left, the budget is spent, or enough trunks and the rest are farther. */
        boolean enough() {
            if (next >= todo.size() || loaded >= MAX_CHUNKS) return true;
            if (System.nanoTime() - started > 60_000_000_000L) return true;   // a minute at most
            if (first > 0 && next >= first && !found.isEmpty()) return true;   // (hay, and all villages in reach looked at)
            if (found.size() < ENOUGH) return false;
            double best = Double.MAX_VALUE;
            for (Trunk t : found) best = Math.min(best, t.score());
            ChunkPos n = todo.get(next);
            double nd = Math.sqrt(Math.pow(n.getMiddleBlockX() - from.getX(), 2) + Math.pow(n.getMiddleBlockZ() - from.getZ(), 2)) - 12;
            return nd > best + 48;
        }

        void finish() {
            found.sort(Comparator.comparingDouble(Trunk::score));
            List<Trunk> out = new ArrayList<>();
            for (Trunk t : found) {
                boolean near = false;
                for (Trunk o : out) if (o.pos.distManhattan(t.pos) < 3) { near = true; break; }
                if (!near) out.add(t);
                if (out.size() >= 16) break;
            }
            mcbc.McbcMod.LOG.info("[mcbc] treescan: {} chunks read, {} trunks, {} ms", loaded, found.size(), (System.nanoTime() - started) / 1_000_000);
            done.complete(out);
        }

        /** Server thread: the trunks in one loaded chunk. */
        void read(LevelChunk c) {
            ChunkPos cp = c.getPos();
            BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
            int minY = level.getMinY();
            if (webs(want)) { readAll(c, q, minY, 400); return; }
            if (hay(want)) { readAll(c, q, minY, 24); return; }   // (in the open or under a roof)
            for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
                int x = cp.getMinBlockX() + lx, z = cp.getMinBlockZ() + lz;
                int top = c.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz);
                BlockState above = null;
                // down from the top through leaves, logs, water and things one walks through (snow layers, flowers)
                for (int y = top; y > Math.max(minY, top - 48); y--) {
                    BlockState s = c.getBlockState(q.set(x, y, z));
                    if (above != null && want.contains(above.getBlock()) && s.blocksMotion() && !s.is(BlockTags.LEAVES) && !s.is(BlockTags.LOGS)) {
                        add(c, new BlockPos(x, y + 1, z));
                        break;
                    }
                    // the ground (not a tree, not water): nothing under it is a tree's trunk (cave and mineshaft logs)
                    if (!s.isAir() && !s.is(BlockTags.LOGS) && !s.is(BlockTags.LEAVES) && s.getFluidState().isEmpty() && s.blocksMotion()) break;
                    above = s;
                }
            }
        }

        /** Server thread: the web or bale of this chunk, down to {@code depth} below the surface, that is best to get to (one is enough: where one is there are more, and Baritone sees those). */
        void readAll(LevelChunk c, BlockPos.MutableBlockPos q, int minY, int depth) {
            ChunkPos cp = c.getPos();
            Trunk best = null;
            for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
                int x = cp.getMinBlockX() + lx, z = cp.getMinBlockZ() + lz, top = c.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz);
                // (a mineshaft under the sea: 20 dives at its webs, each called off for want of air) the way down would start in water
                if (!c.getBlockState(q.set(x, top, z)).getFluidState().isEmpty()) continue;
                for (int y = top; y > Math.max(minY, top - depth); y--) {
                    if (!want.contains(c.getBlockState(q.set(x, y, z)).getBlock())) continue;
                    Trunk t = new Trunk(q.immutable(), (int) Math.hypot(x - from.getX(), z - from.getZ()), Math.abs(y - from.getY()), false);
                    if ((best == null || t.score() < best.score()) && takes(t.pos())) best = t;
                }
            }
            if (best != null) found.add(best);
        }

        /** Neither in the base nor one of those to skip. */
        boolean takes(BlockPos p) {
            if (keepOut != null && keepOut.test(p)) return false;
            for (BlockPos s : skip) if (s.distManhattan(p) <= 2) return false;
            return true;
        }

        void add(LevelChunk c, BlockPos base) {
            if (!takes(base)) return;
            // dry = a cell beside the foot of the trunk (at its level or one up) a player can stand in: no water in it
            // or under it, nothing solid in it, solid ground under it. Wet = none of those, and water there (not a bush's leaves all round, or a bump in the ground)
            boolean dry = false, water = false;
            for (int[] o : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                for (int up = 0; up <= 1 && !dry; up++) {
                    BlockPos n = base.offset(o[0], up, o[1]);
                    // (never a chunk that is not loaded: that would load it on the server thread)
                    LevelChunk nc = level.getChunkSource().getChunkNow(n.getX() >> 4, n.getZ() >> 4);
                    if (nc == null) continue;
                    BlockState feet = nc.getBlockState(n), under = nc.getBlockState(n.below());
                    if (!feet.getFluidState().isEmpty() || !under.getFluidState().isEmpty()) water = true;
                    if (feet.getFluidState().isEmpty() && !feet.blocksMotion() && under.getFluidState().isEmpty() && under.blocksMotion()) dry = true;
                }
                if (dry) break;
            }
            int dx = base.getX() - from.getX(), dz = base.getZ() - from.getZ();
            found.add(new Trunk(base, (int) Math.sqrt((double) dx * dx + (double) dz * dz), Math.abs(base.getY() - from.getY()), water && !dry));
        }
    }
}
