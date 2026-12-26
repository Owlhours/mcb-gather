package mcb.gather;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Concrete for gathering (-Dmcbc.concrete=on, off by default): concrete has no recipe; its powder is put into water, turns
 * to concrete, and is mined back with a pickaxe. This class holds what needs no game: the "recipe" the planner follows
 * ({@link Recipe.Station#WATER}, a {@link Step.Harden}), and which water cell will do.
 */
public final class Concrete {
    private Concrete() { }

    public static final boolean ON = !"off".equalsIgnoreCase(System.getProperty("mcbc.concrete", "on"));

    static final List<String> COLOURS = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
        "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    /** Concrete drops nothing without a pickaxe (any pickaxe will do). */
    public static final List<String> PICKAXES = List.of("wooden_pickaxe", "golden_pickaxe", "stone_pickaxe", "copper_pickaxe",
        "iron_pickaxe", "diamond_pickaxe", "netherite_pickaxe");

    public static boolean isConcrete(String item) {
        return item.endsWith("_concrete") && COLOURS.contains(item.substring(0, item.length() - "_concrete".length()));
    }

    /** The planner's recipes: the game's own, and with {@code on} one water "recipe" per colour. */
    public static List<Recipe> recipes(List<Recipe> game, boolean on) {
        if (!on) return game;
        List<Recipe> out = new ArrayList<>(game);
        for (String c : COLOURS)
            out.add(new Recipe("mcbc:harden_" + c + "_concrete", Recipe.Station.WATER, c + "_concrete", 1, List.of(List.of(c + "_concrete_powder")), 0));
        return out;
    }

    /**
     * After a gather of {@code item} failed: the concrete colours of the goal that are the only reason for it (their dye's
     * flower, or sand and gravel nothing else wants). Empty when the rest of the goal needs it too.
     */
    public static List<String> blamed(Planner planner, Map<String, Integer> goal, Map<String, Integer> have, String item) {
        List<String> out = new ArrayList<>();
        java.util.Map<String, Integer> rest = new java.util.LinkedHashMap<>(goal);
        rest.keySet().removeIf(Concrete::isConcrete);
        if (gathers(planner.plan(rest, have, Set.of(), null), item)) return out;
        for (var e : goal.entrySet())
            if (isConcrete(e.getKey()) && gathers(planner.plan(Map.of(e.getKey(), e.getValue()), have, Set.of(), null), item)) out.add(e.getKey());
        return out;
    }

    private static boolean gathers(Plan p, String item) {
        for (Step s : p.steps()) if (s instanceof Step.Gather g && g.anyOf().contains(item)) return true;
        return false;
    }

    // ------------------------------------------------------------------------------------------------ where it goes in

    /** What the spot rule asks of the world. */
    public interface World {
        /** The block at the cell, registry name without the namespace; "air" for nothing. */
        String block(int x, int y, int z);
        /** A water source there. */
        boolean source(int x, int y, int z);
        /** In or beside the build box or the base: nothing is put down or stood on here. */
        boolean barred(int x, int y, int z);
    }

    /** The water cell the powder goes into (on a solid floor, so it cannot fall), and the dry cell to stand in beside it. */
    public record Spot(int x, int y, int z, int standX, int standY, int standZ) { }

    /** Natural ground: the floor under the water and the block stood on are one of these, never a placed-looking block. */
    private static final Set<String> GROUND = Set.of("dirt", "grass_block", "coarse_dirt", "podzol", "mycelium", "rooted_dirt", "sand", "red_sand",
        "gravel", "clay", "stone", "deepslate", "granite", "diorite", "andesite", "tuff", "sandstone", "red_sandstone", "terracotta", "calcite",
        "moss_block", "snow_block");

    /** Grows by itself and has nothing to stand on or bump into. */
    private static final Set<String> PLANTS = Set.of("air", "cave_air", "short_grass", "tall_grass", "fern", "large_fern", "dead_bush", "bush",
        "short_dry_grass", "tall_dry_grass", "leaf_litter", "firefly_bush", "dandelion", "poppy", "allium", "oxeye_daisy", "lily_of_the_valley",
        "cornflower", "azure_bluet", "blue_orchid", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "wildflowers", "pink_petals",
        "sunflower", "lilac", "rose_bush", "peony", "snow");

    /** What may be round a spot besides {@link #PLANTS} without being taken for somebody's work ({@link GatherRules#natural} minus these two). */
    private static boolean wild(String b) {
        if (b.equals("water") || PLANTS.contains(b) || b.equals("seagrass") || b.equals("tall_seagrass") || b.equals("kelp_plant") || b.equals("lily_pad")) return true;
        return GatherRules.natural(b) && !b.equals("cobblestone") && !b.equals("mossy_cobblestone");
    }

    private static long sq(long v) { return v * v; }

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /**
     * The spot with its water at this cell, or null. The water: one deep on natural ground, open above, with sources on at
     * least two sides (mining the block gives the water back). Beside it at the same height natural ground with two open
     * cells on it. Round it nothing anybody built.
     */
    public static Spot spot(World w, int x, int y, int z) { return spot(w, x, y, z, x, z); }

    /**
     * {@link #spot}, standing on the dry side nearest to {@code fromX, fromZ}: the far side of the water is reached through
     * it, and a bot that drops into a one-deep trench on the way can stay there.
     */
    public static Spot spot(World w, int x, int y, int z, int fromX, int fromZ) {
        if (!w.block(x, y, z).equals("water") || !w.source(x, y, z) || w.barred(x, y, z)) return null;
        if (!GROUND.contains(w.block(x, y - 1, z)) || !PLANTS.contains(w.block(x, y + 1, z))) return null;
        int sources = 0;
        for (int[] d : SIDES) if (w.source(x + d[0], y, z + d[1])) sources++;
        if (sources < 2) return null;
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = -1; dy <= 2; dy++)
            if (!wild(w.block(x + dx, y + dy, z + dz))) return null;
        int[][] near = SIDES.clone();
        java.util.Arrays.sort(near, java.util.Comparator.comparingLong(d -> sq(x + d[0] - (long) fromX) + sq(z + d[1] - (long) fromZ)));
        for (int[] d : near) {
            int sx = x + d[0], sz = z + d[1];
            if (GROUND.contains(w.block(sx, y, sz)) && PLANTS.contains(w.block(sx, y + 1, sz)) && PLANTS.contains(w.block(sx, y + 2, sz))
                && !w.barred(sx, y, sz)) return new Spot(x, y, z, sx, y + 1, sz);
        }
        return null;
    }
}
