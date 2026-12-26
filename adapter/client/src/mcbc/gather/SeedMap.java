package mcbc.gather;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

/**
 * Where a block the gatherer wants grows, from the world seed: the game's own biome math (the multi-noise biome source
 * and its climate sampler) run on a worker thread, nothing generated and nothing written to the save. Used when the
 * blocks are not in the loaded chunks (no oak near a snowy spawn, no sand inland): it lists places, nearest first,
 * whose biome grows them; the gatherer walks to each in turn and looks with its own eyes on arrival (the seed knows the
 * world as it was generated, not what players changed since).
 *
 * <p>Which biome grows which log is read from the biomes' own tree features (the trunk block of every tree feature the
 * biome places). Sand: desert and beaches; red sand: badlands. In singleplayer the seed, generator and biomes come from
 * the integrated server (data packs included); on a server, {@code /mcbc seed <number>} gives the seed and the vanilla
 * overworld is assumed. {@code /mcbc seed off} turns it off ({@code -Dmcbc.seedmap=false} at start).
 */
public final class SeedMap {
    private SeedMap() { }

    public static volatile boolean enabled = !"false".equals(System.getProperty("mcbc.seedmap"));
    /** A seed given by hand (for servers); null = the integrated server's. */
    public static volatile Long manualSeed;
    static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "mcbc-seedmap"); t.setDaemon(true); return t; });

    /** Biomes with few trees: a place in one counts as farther away (3x), so a forest a little farther wins. */
    static final Set<String> SPARSE = Set.of("plains", "sunflower_plains", "snowy_plains", "meadow", "windswept_hills", "windswept_gravelly_hills",
        "river", "frozen_river", "beach", "snowy_beach", "stony_shore", "savanna_plateau", "windswept_savanna", "ice_spikes", "desert", "badlands", "eroded_badlands");

    /**
     * The heights a column's biome is asked at. Up to y 160: wooded badlands plateaus, groves and windswept forests sit
     * above y 110 (seen: oaks on a plateau at y 119 that samples at 72 and 110 called plain badlands).
     */
    private static final int[] HEIGHTS = {64, 96, 128, 160};

    /** One world's view: biome source + sampler + the block -> biomes table; given = made from the seed given by hand. */
    private record World(long seed, boolean given, BiomeSource source, Climate.Sampler sampler, Map<String, Set<String>> grows) { }

    private static World world;

    /** Whether the player is in the overworld, the only one known here (a server may call its overworlds something else). */
    static boolean overworld(Minecraft mc) {
        if (mc.level == null) return true;
        var d = mc.level.dimension();
        return mc.getSingleplayerServer() != null ? d == Level.OVERWORLD : d != Level.NETHER && d != Level.END;
    }

    private static synchronized World world(Minecraft mc) {
        if (!overworld(mc)) return null;
        var server = mc.getSingleplayerServer();
        long seed;
        if (manualSeed != null) seed = manualSeed;
        else if (server != null) seed = server.overworld().getSeed();
        else return null;
        boolean given = manualSeed != null;
        BiomeSource own = given ? null : server.overworld().getChunkSource().getGenerator().getBiomeSource();
        // (the seed alone does not tell a world: flat, large biomes, a data pack, another save with the same seed)
        if (world != null && world.seed == seed && world.given == given && (given || world.source == own)) return world;
        if (!given) {
            ServerLevel lvl = server.overworld();
            world = new World(seed, false, own, lvl.getChunkSource().randomState().sampler(), grows(lvl.registryAccess().lookupOrThrow(Registries.BIOME)));
        } else {
            HolderLookup.Provider lookup = VanillaRegistries.createLookup();
            RandomState rs = RandomState.create(lookup, NoiseGeneratorSettings.OVERWORLD, seed);
            var params = lookup.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST).getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
            world = new World(seed, true, MultiNoiseBiomeSource.createFromPreset(params), rs.sampler(), grows(lookup.lookupOrThrow(Registries.BIOME)));
        }
        return world;
    }

    /** block id -> biome ids that grow it (logs from the tree features; sand kinds by hand). */
    static Map<String, Set<String>> grows(HolderLookup<Biome> biomes) {
        Map<String, Set<String>> out = new HashMap<>();
        RandomSource r = RandomSource.create(0);
        biomes.listElements().forEach(h -> {
            String bid = h.key().identifier().getPath();
            // only land on the surface: oceans, rivers and cave biomes list tree features too (for rare cases), no forest
            if (bid.contains("ocean") || bid.contains("river") || bid.contains("caves") || bid.equals("deep_dark") || bid.contains("beach")) return;
            for (var set : h.value().getGenerationSettings().features()) {
                for (Holder<PlacedFeature> pf : set) {
                    pf.value().getFeatures().forEach(cf -> {
                        if (!(cf.value().config() instanceof TreeConfiguration tc)) return;
                        for (int i = 0; i < 4; i++) {
                            Block b = trunk(tc.trunkProvider, r);
                            if (b != null) out.computeIfAbsent(BuiltInRegistries.BLOCK.getKey(b).getPath(), k -> new HashSet<>()).add(bid);
                        }
                    });
                }
            }
        });
        for (var e : new ArrayList<>(out.entrySet()))   // a tree's leaves grow where its trunk does (saplings, apples)
            if (e.getKey().endsWith("_log")) out.put(e.getKey().replace("_log", "_leaves"), e.getValue());
        out.put("sand", new HashSet<>(Set.of("desert", "beach", "snowy_beach")));
        out.put("sheep", new HashSet<>(Set.of("plains", "sunflower_plains", "meadow")));   // (not a block: ShearAction)
        out.put("red_sand", new HashSet<>(Set.of("badlands", "eroded_badlands", "wooded_badlands")));
        Set<String> mountains = Set.of("cherry_grove", "frozen_peaks", "grove", "jagged_peaks", "meadow", "snowy_slopes", "stony_peaks",
            "windswept_forest", "windswept_gravelly_hills", "windswept_hills");   // where emerald ore generates
        out.put("emerald_ore", new HashSet<>(mountains));
        out.put("deepslate_emerald_ore", new HashSet<>(mountains));
        // wild plants, by hand from the biomes' features (26.2). Lilac and lily of the valley also grow in plain forests,
        // one patch in 140 chunks: left out, or the near forests would fill the places tried
        hand(out, "bamboo", "bamboo_jungle", "jungle");
        hand(out, "cocoa", "jungle", "sparse_jungle");
        hand(out, "cactus", "desert", "badlands", "eroded_badlands", "wooded_badlands");
        hand(out, "moss_block", "lush_caves");
        hand(out, "poppy", "plains", "sunflower_plains", "meadow", "flower_forest");
        hand(out, "azure_bluet", "meadow", "flower_forest", "plains", "sunflower_plains");
        hand(out, "cornflower", "meadow", "flower_forest", "plains", "sunflower_plains");
        hand(out, "orange_tulip", "flower_forest", "plains", "sunflower_plains");
        hand(out, "blue_orchid", "swamp");
        hand(out, "lily_of_the_valley", "flower_forest");
        hand(out, "lilac", "flower_forest");
        hand(out, "sunflower", "sunflower_plains");
        hand(out, "closed_eyeblossom", "pale_garden");
        hand(out, "pink_petals", "cherry_grove");
        hand(out, "dandelion", "plains", "sunflower_plains", "meadow", "flower_forest");
        hand(out, "oxeye_daisy", "meadow", "flower_forest", "plains", "sunflower_plains");
        hand(out, "allium", "meadow", "flower_forest");
        for (String f : new String[] {"red_tulip", "white_tulip", "pink_tulip"}) hand(out, f, "flower_forest", "plains", "sunflower_plains");
        hand(out, "peony", "flower_forest");
        hand(out, "rose_bush", "flower_forest");
        hand(out, "wildflowers", "birch_forest", "old_growth_birch_forest", "meadow");
        hand(out, "cactus_flower", "desert", "badlands", "eroded_badlands", "wooded_badlands");
        hand(out, "leaf_litter", "forest", "dark_forest");
        hand(out, "firefly_bush", "swamp");
        hand(out, "sugar_cane", "swamp", "desert", "beach", "river");
        hand(out, "melon", "jungle", "bamboo_jungle", "sparse_jungle");
        hand(out, "lily_pad", "swamp", "mangrove_swamp");
        hand(out, "brown_mushroom", "swamp", "old_growth_pine_taiga", "old_growth_spruce_taiga", "dark_forest", "mushroom_fields");
        hand(out, "red_mushroom", "dark_forest", "mushroom_fields", "swamp");
        hand(out, "snow_block", "grove", "snowy_slopes", "jagged_peaks", "frozen_peaks", "ice_spikes");
        for (String f : new String[] {"mud", "mangrove_roots", "muddy_mangrove_roots"}) hand(out, f, "mangrove_swamp");
        hand(out, "calcite", "stony_peaks");
        hand(out, "pale_moss_block", "pale_garden");
        for (String f : new String[] {"azalea", "flowering_azalea", "spore_blossom", "big_dripleaf", "rooted_dirt"}) hand(out, f, "lush_caves");
        // (azalea trees stand over lush caves; no biome's tree features list them)
        if (mcb.gather.Sources.shearsOn()) for (String f : new String[] {"azalea_leaves", "flowering_azalea_leaves"}) hand(out, f, "lush_caves");
        hand(out, "pointed_dripstone", "dripstone_caves");
        hand(out, "dripstone_block", "dripstone_caves");
        hand(out, "sulfur", "sulfur_caves");
        hand(out, "cinnabar", "sulfur_caves");
        return out;
    }

    private static void hand(Map<String, Set<String>> out, String block, String... biomes) {
        out.put(block, new HashSet<>(Set.of(biomes)));
    }

    private static Block trunk(BlockStateProvider p, RandomSource r) {
        try {
            return p.getState(null, r, net.minecraft.core.BlockPos.ZERO).getBlock();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Whether the seed map can say anything about these blocks in this game. */
    public static boolean knows(Minecraft mc, List<String> blocks) {
        // the map is the overworld's: in the Nether or the End it would send the player to overworld coordinates
        if (!enabled || mc.level == null || mc.level.dimension() != net.minecraft.world.level.Level.OVERWORLD) return false;
        World w = world(mc);
        if (w == null) return false;
        for (String b : blocks) if (w.grows.containsKey(b)) return true;
        return false;
    }

    /** Whether these blocks grow only in cave biomes (moss, azalea, dripstone, sulfur): looked for far underground. */
    static boolean underground(Minecraft mc, List<String> blocks) {
        World w = enabled ? world(mc) : null;
        if (w == null) return false;
        Set<String> biomes = new HashSet<>();
        for (String b : blocks) biomes.addAll(w.grows.getOrDefault(b, Set.of()));
        return !biomes.isEmpty() && biomes.stream().allMatch(b -> b.endsWith("_caves"));
    }

    /** Whether the biome the player stands in grows any of these blocks. */
    static boolean growsHere(Minecraft mc, List<String> blocks) {
        World w = enabled ? world(mc) : null;
        if (w == null || mc.player == null) return false;
        // at its own height and up where the surface of a mountain is (down in a cave the biome is the cave's)
        for (int y : new int[] {mc.player.getBlockY(), 96, 160}) {
            var h = w.source.getNoiseBiome(mc.player.getBlockX() >> 2, y >> 2, mc.player.getBlockZ() >> 2, w.sampler);
            String here = h.unwrapKey().map(k -> k.identifier().getPath()).orElse("?");
            if (blocks.stream().anyMatch(b -> w.grows.getOrDefault(b, Set.of()).contains(here))) return true;
        }
        return false;
    }

    /**
     * For {@link TreeScan}: a test "does the biome at block x z grow any of these blocks", or null when the seed map
     * knows nothing here (off, no seed, or none of the blocks grows in a biome it knows).
     */
    static java.util.function.Predicate<int[]> biomeFilter(Minecraft mc, List<String> blocks) {
        if (!enabled) return null;
        World w;
        try { w = world(mc); } catch (RuntimeException e) { return null; }
        if (w == null) return null;
        Set<String> want = new HashSet<>();
        for (String b : blocks) want.addAll(w.grows.getOrDefault(b, Set.of()));
        if (want.isEmpty()) return null;
        Map<Holder<Biome>, Boolean> memo = new java.util.concurrent.ConcurrentHashMap<>();
        return xz -> {
            for (int y : HEIGHTS) {
                Holder<Biome> h = w.source.getNoiseBiome(xz[0] >> 2, y >> 2, xz[1] >> 2, w.sampler);
                if (memo.computeIfAbsent(h, k -> want.contains(k.unwrapKey().map(key -> key.identifier().getPath()).orElse("?")))) return true;
            }
            return false;
        };
    }

    /** The biomes villages begin in (tags has_structure/village_*). */
    private static final Set<String> VILLAGE = Set.of("plains", "meadow", "desert", "savanna", "snowy_plains", "taiga");

    /**
     * For {@link TreeScan}: the chunks {x, z} within {@code radius} blocks where the seed and the biome allow a village, nearest first.
     * Empty when no seed is known.
     */
    static List<int[]> villages(Minecraft mc, int x0, int z0, int radius) {
        if (!enabled) return List.of();
        World w;
        try { w = world(mc); } catch (RuntimeException e) { return List.of(); }
        if (w == null) return List.of();
        List<int[]> out = new ArrayList<>();
        for (int[] c : mcb.gather.Villages.near(w.seed, x0 >> 4, z0 >> 4, radius >> 4)) {
            for (int y : HEIGHTS) {
                Holder<Biome> h = w.source.getNoiseBiome((c[0] << 2) + 2, y >> 2, (c[1] << 2) + 2, w.sampler);
                if (VILLAGE.contains(h.unwrapKey().map(key -> key.identifier().getPath()).orElse("?"))) { out.add(c); break; }
            }
        }
        return out;
    }

    /** One place to try: block x z, the biome there, its distance from where the search started. */
    public record Spot(int x, int z, String biome, int dist) {
        @Override public String toString() { return biome + " at " + x + " " + z + " (" + dist + " blocks)"; }
    }

    /**
     * Places nearest first (sparse biomes counted 3x farther) whose biome grows any of the blocks, at least 96 blocks
     * apart, out to {@code radius}; off the client thread. Empty when nothing grows them or no seed is known.
     */
    public static CompletableFuture<List<Spot>> find(Minecraft mc, List<String> blocks, int x0, int z0, int radius) {
        World w;
        try { w = world(mc); } catch (RuntimeException e) { return CompletableFuture.completedFuture(List.of()); }
        if (w == null) return CompletableFuture.completedFuture(List.of());
        Set<String> want = new HashSet<>();
        for (String b : blocks) want.addAll(w.grows.getOrDefault(b, Set.of()));
        if (want.isEmpty()) return CompletableFuture.completedFuture(List.of());
        return mcbc.StepHold.track(CompletableFuture.supplyAsync(() -> search(w, want, x0, z0, radius), POOL));
    }

    static List<Spot> search(World w, Set<String> want, int x0, int z0, int radius) {
        record Hit(int x, int z, String b, double score, int d) { }
        List<Hit> hits = new ArrayList<>();
        Map<Holder<Biome>, String> names = new HashMap<>();
        // a cave biome (moss: lush caves) shows only underground
        int[] heights = want.stream().allMatch(b -> b.endsWith("_caves")) ? new int[] {-16, 16, 40} : HEIGHTS;
        for (int r = 0; r <= radius; r += 16) {
            int step = r < 512 ? 16 : 32;
            if (r % step != 0) continue;
            // the square ring at distance r, every `step` blocks
            List<int[]> pts = new ArrayList<>();
            if (r == 0) pts.add(new int[] {0, 0});
            else {
                for (int i = -r; i <= r; i += step) { pts.add(new int[] {i, -r}); pts.add(new int[] {i, r}); }
                for (int i = -r + step; i <= r - step; i += step) { pts.add(new int[] {-r, i}); pts.add(new int[] {r, i}); }
            }
            for (int[] p : pts) {
                int x = x0 + p[0], z = z0 + p[1];
                for (int y : heights) {
                    Holder<Biome> h = w.source.getNoiseBiome(x >> 2, y >> 2, z >> 2, w.sampler);
                    String n = names.computeIfAbsent(h, k -> k.unwrapKey().map(key -> key.identifier().getPath()).orElse("?"));
                    if (!want.contains(n)) continue;
                    int d = (int) Math.sqrt((double) p[0] * p[0] + (double) p[1] * p[1]);
                    hits.add(new Hit(x, z, n, d * (SPARSE.contains(n) ? 3.0 : 1.0), d));
                    break;
                }
            }
        }
        hits.sort((a, b) -> Double.compare(a.score, b.score));
        List<Spot> out = new ArrayList<>();
        for (Hit h : hits) {
            boolean near = false;
            for (Spot s : out) if ((long) (s.x - h.x) * (s.x - h.x) + (long) (s.z - h.z) * (s.z - h.z) < 96L * 96) { near = true; break; }
            if (near) continue;
            out.add(new Spot(h.x, h.z, h.b, h.d));
            if (out.size() >= 8) break;
        }
        return out;
    }

    /** For /mcbc seed: what it knows. */
    public static String describe(Minecraft mc) {
        if (!enabled) return "the seed map is off";
        if (!overworld(mc)) return "the seed map knows the overworld only";
        World w;
        try { w = world(mc); } catch (RuntimeException e) { return "the seed map failed: " + e; }
        if (w == null) return "no seed known: give one with /mcbc seed <number> (servers), or play singleplayer";
        var pl = mc.player;
        String here = pl == null ? "?" : w.source.getNoiseBiome(pl.getBlockX() >> 2, pl.getBlockY() >> 2, pl.getBlockZ() >> 2, w.sampler).unwrapKey().map(k -> k.identifier().getPath()).orElse("?");
        mcbc.McbcMod.LOG.info("[mcbc] seedmap: oak_log grows in {}; here {}", w.grows.get("oak_log"), here);
        // (never the number itself: the game copies every chat line into latest.log)
        return "biome here (seed map): " + here + ". seed map on (" + (manualSeed != null ? "the seed you gave is set, vanilla overworld assumed" : "this world's seed is set") + "): knows where "
            + w.grows.size() + " kinds of natural block grow";
    }
}
