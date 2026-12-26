package mcb.gather;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which natural overworld blocks v1 breaks for which item, and what each costs. This is the one hand-made table of the
 * gatherer: it is not a recipe list (recipes come from the game) but the set of blocks the bot is allowed to go out and
 * break, with the item each drops without Silk Touch. What tool each needs is asked of the game. {@link #ENTITIES} is
 * the same for items taken from a mob.
 *
 * <p>Costs are in "crafts" (one crafting action = 1): about what a block takes to find, reach and break, per item.
 */
public final class Sources {
    private Sources() { }

    /** One natural block: the item it drops, items per block (average), cost per block. */
    public record Natural(String block, String drops, double perBlock, double cost) { }

    public static final List<Natural> NATURAL = List.of(
        // wood: every overworld log drops itself
        n("oak_log", 2), n("birch_log", 2), n("spruce_log", 2), n("jungle_log", 2.5), n("acacia_log", 2.5),
        n("dark_oak_log", 2.5), n("mangrove_log", 3), n("cherry_log", 3), n("pale_oak_log", 3),
        // ground
        new Natural("grass_block", "dirt", 1, 1), new Natural("dirt", "dirt", 1, 1), n("coarse_dirt", 1.5),
        n("sand", 1.2), n("red_sand", 2), n("gravel", 1.5), new Natural("clay", "clay_ball", 4, 3),
        // stone
        new Natural("stone", "cobblestone", 1, 1.5), new Natural("deepslate", "cobbled_deepslate", 1, 3),
        n("granite", 2), n("diorite", 2), n("andesite", 2), n("tuff", 3), n("sandstone", 2), n("red_sandstone", 3),
        // ores
        new Natural("coal_ore", "coal", 1, 6), new Natural("deepslate_coal_ore", "coal", 1, 9),
        new Natural("iron_ore", "raw_iron", 1, 9), new Natural("deepslate_iron_ore", "raw_iron", 1, 12),
        new Natural("copper_ore", "raw_copper", 3.5, 9), new Natural("deepslate_copper_ore", "raw_copper", 3.5, 12),
        // rarer and deeper: drop counts from the loot tables, cost by how thin the veins are
        new Natural("redstone_ore", "redstone", 4.5, 15), new Natural("deepslate_redstone_ore", "redstone", 4.5, 18),
        new Natural("lapis_ore", "lapis_lazuli", 6.5, 18), new Natural("deepslate_lapis_ore", "lapis_lazuli", 6.5, 21),
        new Natural("gold_ore", "raw_gold", 1, 18), new Natural("deepslate_gold_ore", "raw_gold", 1, 21),
        new Natural("diamond_ore", "diamond", 1, 30), new Natural("deepslate_diamond_ore", "diamond", 1, 33),
        new Natural("emerald_ore", "emerald", 1, 40), new Natural("deepslate_emerald_ore", "emerald", 1, 43),
        // wild plants a lot is crafted from; none needs a tool. Where each grows: SeedMap
        n("bamboo", 1.5), n("cactus", 2.5), n("moss_block", 4), new Natural("cocoa", "cocoa_beans", 1.7, 4),
        n("poppy", 2), n("azure_bluet", 2.5), n("cornflower", 4), n("orange_tulip", 3), n("blue_orchid", 4),
        n("lily_of_the_valley", 4), n("lilac", 6.5), n("sunflower", 5), n("closed_eyeblossom", 5),
        new Natural("pink_petals", "pink_petals", 2.5, 9),
        // the rest of the hand and iron-tool finds. Blocks the bot can already craft (coloured
        // terracotta, mossy cobblestone, moss carpet, amethyst block) are left to crafting: a far biome is a worse bet
        n("dandelion", 2), n("oxeye_daisy", 2.5), n("allium", 3), n("red_tulip", 3), n("white_tulip", 3),
        n("pink_tulip", 3), n("cactus_flower", 4), n("peony", 7), n("rose_bush", 6),
        new Natural("wildflowers", "wildflowers", 2.5, 6), new Natural("leaf_litter", "leaf_litter", 2, 2),
        n("firefly_bush", 6), n("sugar_cane", 2), n("pumpkin", 15), new Natural("melon", "melon_slice", 5, 4),
        n("lily_pad", 4), n("brown_mushroom", 5), n("red_mushroom", 7), new Natural("snow_block", "snowball", 4, 1.5),
        n("mud", 2), n("mangrove_roots", 2), n("muddy_mangrove_roots", 3), n("calcite", 6), n("smooth_basalt", 8),
        new Natural("amethyst_cluster", "amethyst_shard", 2, 24), n("pale_moss_block", 3),
        // caves
        n("azalea", 5), n("flowering_azalea", 6), n("spore_blossom", 8), n("big_dripleaf", 6), n("rooted_dirt", 4),
        n("pointed_dripstone", 5), n("dripstone_block", 5), n("sulfur", 5), n("cinnabar", 5),
        // chance drops: perBlock is the loot table's chance, the executor walks to the drop itself (see CHANCE)
        new Natural("gravel", "flint", 0.1, 1.5),
        new Natural("oak_leaves", "apple", 0.005, 0.3), new Natural("dark_oak_leaves", "apple", 0.005, 0.3),
        new Natural("oak_leaves", "oak_sapling", 0.05, 0.3), new Natural("birch_leaves", "birch_sapling", 0.05, 0.3),
        new Natural("spruce_leaves", "spruce_sapling", 0.05, 0.3), new Natural("jungle_leaves", "jungle_sapling", 0.025, 0.3),
        new Natural("acacia_leaves", "acacia_sapling", 0.05, 0.3), new Natural("dark_oak_leaves", "dark_oak_sapling", 0.05, 0.3),
        new Natural("cherry_leaves", "cherry_sapling", 0.05, 0.3), new Natural("pale_oak_leaves", "pale_oak_sapling", 0.05, 0.3),
        new Natural("short_grass", "wheat_seeds", 0.125, 0.3), new Natural("tall_grass", "wheat_seeds", 0.125, 0.3),
        new Natural("fern", "wheat_seeds", 0.125, 0.3), new Natural("large_fern", "wheat_seeds", 0.125, 0.3),
        // obsidian: not gone looking for but made, water on a lava pool (Step.Obsidian); the cost is the pour and the
        // 9.4 s a block with a diamond pickaxe. The row is here so that its tools are asked of the game like the others'
        new Natural(Planner.OBSIDIAN, Planner.OBSIDIAN, 1, 20),
        // the leaves blocks themselves (SHEARED); (a cost under 1.5 would have leaf litter smelted from them)
        n("oak_leaves", 1.5), n("birch_leaves", 1.5), n("spruce_leaves", 1.5), n("jungle_leaves", 2), n("acacia_leaves", 2),
        n("dark_oak_leaves", 2), n("mangrove_leaves", 2.5), n("cherry_leaves", 2.5), n("pale_oak_leaves", 2.5),
        n("azalea_leaves", 5), n("flowering_azalea_leaves", 6));

    /**
     * Items that are a block only shears get out whole (the hand gets saplings and sticks from it, and the game does
     * not call shears the block's "right tool"): the source asks for shears, which the plan makes when none are had.
     */
    public static final Set<String> SHEARED = Set.of("oak_leaves", "birch_leaves", "spruce_leaves", "jungle_leaves",
        "acacia_leaves", "dark_oak_leaves", "mangrove_leaves", "cherry_leaves", "pale_oak_leaves", "azalea_leaves",
        "flowering_azalea_leaves");
    /** The log of the trees a leaves block grows on (the tree scan looks for trunks); null: azalea, on oak trunks of its own. */
    public static String trunkOf(String leaves) {
        return !SHEARED.contains(leaves) || leaves.endsWith("azalea_leaves") ? null : leaves.replace("_leaves", "_log");
    }

    /** -Dmcbc.shears=on. Off by default: no source for a leaves block, and nothing below or in the gather run differs. */
    public static boolean shearsOn() { return !"off".equalsIgnoreCase(System.getProperty("mcbc.shears", "on")); }

    /** Plants that shears take whole, so no seeds drop from them. */
    private static final Set<String> SHEARS_TAKE_PLANT = Set.of("short_grass", "tall_grass", "fern", "large_fern");

    /**
     * Whether breaking {@code step}'s blocks with {@code held} in hand loses the drop the step is after, though the item
     * breaks them as fast or faster (so the miner would pick it): shears where a chance drop is wanted from leaves or
     * grass (saplings, apples, seeds), a hoe where the leaves themselves are wanted (an enchanted one beats shears).
     */
    public static boolean spoils(Source step, String held) {
        if (!shearsOn()) return false;
        if (SHEARED.contains(step.item())) return held.endsWith("_hoe");
        if (!held.equals("shears") || !CHANCE.contains(step.item())) return false;
        for (String b : step.blocks()) if (SHEARED.contains(b) || SHEARS_TAKE_PLANT.contains(b)) return true;
        return false;
    }

    /** How many of a natural block are broken for one {@code item} (200 oak leaves for an apple). */
    static double blocksPerItem(String block, String item) {
        for (Natural n : NATURAL) if (n.block.equals(block) && n.drops.equals(item)) return 1 / n.perBlock;
        return 1;
    }

    /** Raw items mined deep down: a broken pickaxe there costs a climb to the surface, so the plan makes a spare. */
    public static final Set<String> DEEP = Set.of("redstone", "lapis_lazuli", "raw_gold", "diamond");

    /**
     * What grows only in the caves: the drop needs no pickaxe (or a wooden one), but getting down to it does, so the
     * plan holds a stone pickaxe or better for them.
     */
    public static final Set<String> CAVE = Set.of("moss_block", "azalea", "flowering_azalea", "spore_blossom",
        "big_dripleaf", "rooted_dirt", "pointed_dripstone", "dripstone_block", "sulfur", "cinnabar");
    /**
     * The raw items the gatherer had before the rarer blocks were added. Only what is made from these is burnt as fuel: a stored
     * sapling, bamboo or jukebox must not go into the furnace just because it can now be had again.
     */
    public static final Set<String> FUEL_RAWS = Set.of("oak_log", "birch_log", "spruce_log", "jungle_log", "acacia_log",
        "dark_oak_log", "mangrove_log", "cherry_log", "pale_oak_log", "dirt", "coarse_dirt", "sand", "red_sand", "gravel",
        "clay_ball", "cobblestone", "cobbled_deepslate", "granite", "diorite", "andesite", "tuff", "sandstone",
        "red_sandstone", "coal", "raw_iron", "raw_copper");

    /**
     * (-Dmcbc.webs=on, off by default) Cobwebs, which hang in old mineshafts: cut with shears they are the web itself, with a sword string. Which of
     * the two falls is in the loot table and not in the block, so the tools stand here. Webs lie deep, so a plan has a pickaxe for the way as well
     * ({@link #WAY}). No wooden sword: it lasts for 29 webs, and a step with a wooden tool counts as digging with a wooden pickaxe.
     */
    public static final boolean WEBS = !"off".equalsIgnoreCase(System.getProperty("mcbc.webs", "on"));
    public static final String WEB = "cobweb";
    /** What a web gives, and what it must be cut with. */
    public static final Map<String, List<String>> WEB_TOOLS = Map.of(WEB, List.of("shears"),
        "string", List.of("stone_sword", "copper_sword", "iron_sword", "diamond_sword", "netherite_sword"));
    /** Dug with on the way to a web and home again: a stone pickaxe (131 blocks) broke under way, 50 blocks below home, and without one the bot does not come up. */
    public static final List<String> WAY = List.of("iron_pickaxe", "diamond_pickaxe", "netherite_pickaxe");

    /** Whether {@code src} is webs to cut (and not some other way to string). */
    public static boolean web(Source src) { return src.blocks().size() == 1 && src.blocks().get(0).equals(WEB); }

    /**
     * (on by default, -Dmcbc.hay=off: not planned) Hay bales, which stand in villages: broken by hand, and each is crafted into 9 wheat. So this one source
     * gives hay, targets, packed mud and bread.
     */
    public static final boolean HAYS = !"off".equalsIgnoreCase(System.getProperty("mcbc.hay", "on"));
    public static final String HAY = "hay_block";

    /**
     * (on by default, -Dmcbc.carve=off: not planned) Carved pumpkins (and the lanterns made from them): the game has no recipe for them, a pumpkin is set down
     * and cut with shears.
     */
    public static final boolean CARVES = !"off".equalsIgnoreCase(System.getProperty("mcbc.carve", "on"));
    public static final Recipe CARVE = Recipe.carve("mcbc:carved_pumpkin", "carved_pumpkin", "pumpkin");
    public static final List<String> SHEARS = List.of("shears");

    /** Whether {@code src} is hay bales to take. */
    public static boolean hay(Source src) { return src.blocks().size() == 1 && src.blocks().get(0).equals(HAY); }

    /** The tools that would take the other thing from what {@code src} breaks: not to be at hand for it. */
    public static List<String> wrongTools(Source src) {
        if (!web(src)) return List.of();
        return src.item().equals(WEB) ? List.of("wooden_sword", "golden_sword", "stone_sword", "copper_sword", "iron_sword", "diamond_sword", "netherite_sword") : List.of("shears");
    }

    /** Items a block drops only now and then: Baritone does not go after such a drop, the gather step walks to it. */
    public static final Set<String> CHANCE = Set.of("flint", "apple", "oak_sapling", "birch_sapling", "spruce_sapling",
        "jungle_sapling", "acacia_sapling", "dark_oak_sapling", "cherry_sapling", "pale_oak_sapling", "wheat_seeds");
    private static final List<String> DIGGING = List.of("stone_pickaxe", "iron_pickaxe", "diamond_pickaxe");

    /**
     * Blocks of the Nether, only for a planner that may go there and only for what the overworld has no block or recipe
     * for (see {@link Planner}). Every one is dug with any pickaxe or by hand: a trip carries a pickaxe anyway. Not here:
     * ancient debris (deep in lava), nether wart and nether bricks (fortress; bricks are smelted from netherrack),
     * nether gold ore (gold by nuggets would take a hill of it).
     */
    public static final List<Natural> NETHER = List.of(
        n("netherrack", 1), new Natural("nether_quartz_ore", "quartz", 1, 6), new Natural("glowstone", "glowstone_dust", 3, 12),
        n("soul_sand", 3), n("soul_soil", 3), n("basalt", 3), n("blackstone", 4), n("magma_block", 6),
        n("crimson_stem", 5), n("warped_stem", 5), n("shroomlight", 12));

    /** One mob an item is taken from without harming it: the entity, the item, what must be held, cost per item. */
    public record FromEntity(String entity, String drops, String tool, double cost) { }

    /** White wool only (a sheared sheep gives 1-3); the other colours are crafted from it with a dye. */
    public static final List<FromEntity> ENTITIES = List.of(new FromEntity("sheep", "white_wool", "shears", 4));

    /** Drops the mob sources unless the switch ({@code -Dmcbc.wool}) is {@code on}: off by default. */
    public static void mobSwitch(Map<String, Source> sources, String value) {
        if (!"on".equalsIgnoreCase(value)) sources.values().removeIf(s -> s.entity() != null);
    }

    private static Natural n(String block, double cost) {
        return new Natural(block, block, 1, cost);
    }

    /** Raw items that need mobs (v1 reports them as "can't get this yet"). */
    public static final Set<String> MOB = Set.of("string", "gunpowder", "slime_ball", "bone", "ender_pearl", "spider_eye",
        "rotten_flesh", "leather", "feather", "ink_sac", "glow_ink_sac", "rabbit_hide", "phantom_membrane", "honeycomb",
        "egg", "turtle_scute", "armadillo_scute", "prismarine_shard", "prismarine_crystals", "nautilus_shell",
        "shulker_shell", "breeze_rod", "blaze_rod", "ghast_tear", "magma_cream", "nether_star", "wither_skeleton_skull",
        "beef", "porkchop", "chicken", "mutton", "rabbit", "cod", "salmon", "tropical_fish", "pufferfish");

    /** Raw items from the nether or the end. */
    public static final Set<String> OTHER_DIMENSION = Set.of("netherrack", "quartz", "nether_quartz_ore", "glowstone_dust",
        "soul_sand", "soul_soil", "basalt", "blackstone", "nether_wart", "crimson_stem", "warped_stem", "ancient_debris",
        "netherite_scrap", "magma_block", "nether_bricks", "nether_brick", "end_stone", "chorus_fruit", "purpur_block",
        "shroomlight", "crying_obsidian", "warped_wart_block", "nether_wart_block", "gilded_blackstone", "nether_gold_ore");

    /** Before the name of a carried tool with silk touch: stone, ores and the like do not drop what is gathered with it, so it is no such tool. */
    public static final String SILK = "silk_touch/";

    /** Every block of the source drops the item itself: silk touch changes nothing (obsidian, sandstone). */
    static boolean sameWithSilk(Source s) { return s.blocks().stream().allMatch(s.item()::equals); }

    /**
     * What is carried, as the planner is to count it: the pickaxes of {@code silk} (name -> how many of them have silk touch)
     * under a name of their own ({@link #SILK}). One the goal asks for stays: it is wanted as it is.
     */
    public static Map<String, Integer> silkApart(Map<String, Integer> have, Map<String, Integer> silk, java.util.Set<String> goal) {
        if (silk.isEmpty()) return have;
        Map<String, Integer> out = new LinkedHashMap<>(have);
        for (var e : silk.entrySet()) {
            if (!e.getKey().endsWith("_pickaxe") || goal.contains(e.getKey())) continue;
            int plain = have.getOrDefault(e.getKey(), 0) - e.getValue();
            if (plain > 0) out.put(e.getKey(), plain); else out.remove(e.getKey());
            out.put(SILK + e.getKey(), e.getValue());
        }
        return out;
    }

    /**
     * The sources for every item the natural blocks drop and the mobs of {@link #ENTITIES} give, given what the game
     * says each block needs held ({@code toolsFor}: block -> items that are the right tool for it; empty or absent =
     * the hand will do).
     */
    public static Map<String, Source> sources(Map<String, List<String>> toolsFor) { return sources(toolsFor, WEBS, HAYS); }

    static Map<String, Source> sources(Map<String, List<String>> toolsFor, boolean webs, boolean hay) { return sources(NATURAL, toolsFor, webs, hay); }

    /** The same for the Nether's blocks (no mineshafts there, so no webs, and no villages, so no hay). */
    public static Map<String, Source> nether(Map<String, List<String>> toolsFor) { return sources(NETHER, toolsFor, false, false); }

    private static Map<String, Source> sources(List<Natural> natural, Map<String, List<String>> toolsFor, boolean webs, boolean hay) {
        Map<String, List<Natural>> byItem = new LinkedHashMap<>();
        boolean shears = shearsOn();
        for (Natural n : natural) if (shears || !SHEARED.contains(n.drops)) byItem.computeIfAbsent(n.drops, k -> new ArrayList<>()).add(n);
        Map<String, Source> out = new LinkedHashMap<>();
        for (var e : byItem.entrySet()) {
            // one source per item: its blocks, a tool that works on every one of them that needs one (the bot may come
            // upon any of them), and the cheapest per-item cost
            List<String> blocks = new ArrayList<>();
            List<String> tools = null;
            double cost = Double.MAX_VALUE;
            for (Natural n : e.getValue()) {
                blocks.add(n.block);
                List<String> t = toolsFor.getOrDefault(n.block, List.of());
                if (!t.isEmpty()) {
                    if (tools == null) tools = new ArrayList<>(t);
                    else tools.retainAll(t);
                }
                cost = Math.min(cost, n.cost / n.perBlock);
            }
            if (tools == null) tools = List.of();
            if (CAVE.contains(e.getKey())) tools = DIGGING;
            if (SHEARED.contains(e.getKey())) tools = List.of("shears");
            out.put(e.getKey(), new Source(e.getKey(), blocks, tools, cost));
        }
        if (webs) for (String item : List.of(WEB, "string")) out.put(item, new Source(item, List.of(WEB), WEB_TOOLS.get(item), 25));
        if (hay) out.put(HAY, new Source(HAY, List.of(HAY), List.of(), 20));
        for (FromEntity e : ENTITIES) out.put(e.drops, new Source(e.drops, List.of(), List.of(e.tool), e.cost, e.entity));
        return out;
    }
}
