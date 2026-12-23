package mcb.gather;

import java.util.HashSet;
import java.util.Set;

/**
 * The may-break rule of gathering (own mining, and the own walker's digging stairs): which block the bot may break on its own. Our judgments only
 * (what is natural, what is a container); what the game knows (the block at a cell) comes in through {@link World}. A block may be
 * broken when it is
 * <ol>
 * <li>natural: a block of the world's own making (ground, stone, ores, logs, leaves, plants, snow, ice ...), not one somebody built
 *     (planks, bricks, glass, doors ...);</li>
 * <li>not inside the base the guard protects ({@link World#guarded});</li>
 * <li>not a container (chests, barrels, shulker boxes, furnaces, hoppers ...): they hold things;</li>
 * <li>not part of the build itself: a block of a kind the schematic uses that stands in the build's own box ({@link World#inBuild}).</li>
 * </ol>
 */
public final class GatherRules {
    /** What the rule asks of the world; the client answers from the game (and BaseGuard.wouldRefuse). */
    public interface World {
        /** The block at the cell, registry name without the namespace ("stone", "oak_log"); "air" for nothing. */
        String block(int x, int y, int z);
        /** The base guard would refuse a break here. */
        boolean guarded(int x, int y, int z);
        /** The cell is in the build's box (the cells the schematic covers). */
        boolean inBuild(int x, int y, int z);
    }

    private static final Set<String> NATURAL = new HashSet<>(Set.of(
        "stone", "granite", "diorite", "andesite", "tuff", "deepslate", "cobblestone", "mossy_cobblestone", "dirt", "grass_block", "coarse_dirt",
        "podzol", "mycelium", "rooted_dirt", "mud", "sand", "red_sand", "gravel", "clay", "sandstone", "red_sandstone", "terracotta", "calcite",
        "dripstone_block", "pointed_dripstone", "moss_block", "moss_carpet", "netherrack", "basalt", "blackstone", "end_stone", "obsidian",
        "snow", "snow_block", "powder_snow", "ice", "packed_ice", "blue_ice", "short_grass", "tall_grass", "fern", "large_fern", "dead_bush",
        "vine", "sugar_cane", "bamboo", "cactus", "kelp", "seagrass", "azalea", "flowering_azalea", "brown_mushroom", "red_mushroom",
        "sweet_berry_bush", "glow_lichen", "hanging_roots", "spore_blossom", "big_dripleaf", "small_dripleaf", "cave_vines", "leaf_litter",
        "pumpkin", "melon", "oak_sapling", "birch_sapling", "spruce_sapling", "jungle_sapling", "acacia_sapling", "dark_oak_sapling"));
    private static final String[] NATURAL_SUFFIX = {"_log", "_leaves", "_ore", "_flower", "_tulip", "_orchid", "_bluet"};
    private static final Set<String> CONTAINERS = Set.of(
        "chest", "trapped_chest", "ender_chest", "barrel", "furnace", "blast_furnace", "smoker", "hopper", "dropper", "dispenser",
        "decorated_pot", "chiseled_bookshelf", "brewing_stand", "crafter", "lectern", "jukebox", "composter");

    private final World w;
    private final Set<String> buildKinds;

    /** @param buildKinds the block kinds the schematic uses (registry names): where they stand in the build's box they are the build */
    public GatherRules(World w, Set<String> buildKinds) {
        this.w = w;
        this.buildKinds = buildKinds == null ? Set.of() : buildKinds;
    }

    /** A block of the world's own making. */
    public static boolean natural(String block) {
        if (NATURAL.contains(block)) return true;
        for (String s : NATURAL_SUFFIX) if (block.endsWith(s)) return true;
        return false;
    }

    /** A block that holds things (breaking it spills or loses them). */
    public static boolean container(String block) {
        return CONTAINERS.contains(block) || block.endsWith("shulker_box") || block.endsWith("_chest");
    }

    /** Why the block at (x,y,z) may not be broken, or null when it may. */
    public String why(int x, int y, int z) {
        String b = w.block(x, y, z);
        if (b == null || b.equals("air") || b.equals("cave_air") || b.equals("void_air")) return "nothing there";
        if (b.equals("bedrock") || b.equals("barrier")) return "unbreakable";
        if (container(b)) return "a container (" + b + ")";
        if (w.guarded(x, y, z)) return "inside the base the guard protects";
        if (w.inBuild(x, y, z) && buildKinds.contains(b)) return "part of the build (" + b + " in its box)";
        if (!natural(b)) return "not natural (" + b + ")";
        return null;
    }

    public boolean mayBreak(int x, int y, int z) { return why(x, y, z) == null; }
}
