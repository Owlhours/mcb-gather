package mcbc.gather;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcb.gather.DigSpeeds;
import mcb.gather.Planner;
import mcb.gather.Recipe;
import mcb.gather.Sources;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What the planner needs to know, read from the running game: every crafting and furnace recipe (from the
 * singleplayer server's recipe manager, so data packs count), which tool each natural block needs for its drop, and
 * the furnace fuels. Items are named by id without the "minecraft:" prefix.
 */
public final class GameFacts {
    /**
     * {@code -Dmcbc.fasterTools=on} (or MCBC_FASTER_TOOLS=on): before a big dig the planner gets a faster tool than the drop
     * needs, when that clearly pays. Off by default (not yet tried in the game): then the planner is told no break speeds.
     */
    private static final boolean FASTER_TOOLS = "on".equalsIgnoreCase(System.getProperty("mcbc.fasterTools", System.getenv().getOrDefault("MCBC_FASTER_TOOLS", "on")));

    /** {@code -Dmcbc.spareTools=on} (or MCBC_SPARE_TOOLS=on), with fasterTools: what the tools a plan wears out are made of is got before the dig. */
    private static final boolean SPARE_TOOLS = "on".equalsIgnoreCase(System.getProperty("mcbc.spareTools", System.getenv().getOrDefault("MCBC_SPARE_TOOLS", "on")));

    final Planner planner;
    /** The same with blaze rods to be had: only to count them ({@link mcb.gather.BlazeRods}). Null until {@link #read} is through. */
    Planner withRods;
    /** The game's recipe for each planner recipe id. */
    final Map<String, net.minecraft.world.item.crafting.Recipe<?>> recipes = new HashMap<>();

    /** What the planner was made of: the recovery rules plan without some of it (Recover). */
    List<Recipe> list;
    Map<String, Integer> fuel;

    private GameFacts(Planner planner) { this.planner = planner; }

    public static String id(Item item) {
        Identifier k = BuiltInRegistries.ITEM.getKey(item);
        return "minecraft".equals(k.getNamespace()) ? k.getPath() : k.toString();
    }

    public static Item item(String id) {
        Identifier k = Identifier.tryParse(id);
        return k == null ? Items.AIR : BuiltInRegistries.ITEM.getValue(k);
    }

    public static Block block(String id) {
        Identifier k = Identifier.tryParse(id);
        return k == null ? null : BuiltInRegistries.BLOCK.getValue(k);
    }

    /** Null with {@code why[0]} set when the game's recipes can't be read here. */
    /** A build's plans may make obsidian on a lava pool . -Dmcbc.obsidian=false: they may not; a portal's kit always may. */
    static boolean obsidianForBuilds() { return !"false".equalsIgnoreCase(System.getProperty("mcbc.obsidian", "true")); }

    static GameFacts read(Minecraft mc, String[] why) { return read(mc, why, obsidianForBuilds()); }

    /** A build's plans may send the bot to the Nether. -Dmcbc.netherTrips=false: they may not. */
    static boolean netherForBuilds() { return !"false".equalsIgnoreCase(System.getProperty("mcbc.netherTrips", "true")); }

    /** The planner that knows the Nether too; null in the Nether itself. */
    Planner netherPlanner;

    private static <T> List<T> all(List<T> a, List<T> b) { List<T> out = new ArrayList<>(a); out.addAll(b); return out; }

    /** {@code obsidian}: plans may make it on a lava pool. */
    static GameFacts read(Minecraft mc, String[] why, boolean obsidian) { return read(mc, why, obsidian, false); }

    /** For a run in the Nether: what is dug there, and nothing of the overworld's. Nothing of it by a recipe (magma blocks of magma cream carried): the run only digs. */
    static GameFacts nether(Minecraft mc, String[] why) { return read(mc, why, false, true); }

    private static GameFacts read(Minecraft mc, String[] why, boolean obsidian, boolean nether) {
        var server = mc.getSingleplayerServer();
        if (server == null) {
            why[0] = "gathering reads the recipes from the game's own server, so it works in singleplayer worlds only for now";
            return null;
        }
        List<Recipe> list = new ArrayList<>();
        GameFacts out = new GameFacts(null);
        for (RecipeHolder<?> h : server.getRecipeManager().getRecipes()) {
            var r = h.value();
            String rid = h.id().identifier().toString();
            try {
                if (r instanceof ShapedRecipe s) {
                    List<List<String>> slots = new ArrayList<>();
                    for (var o : s.getIngredients()) if (o.isPresent()) slots.add(options(o.get()));
                    ItemStack res = result(r);
                    if (res.isEmpty() || slots.isEmpty()) continue;
                    list.add(Recipe.craft(rid, s.getWidth() <= 2 && s.getHeight() <= 2, id(res.getItem()), res.getCount(), slots));
                    out.recipes.put(rid, r);
                } else if (r instanceof ShapelessRecipe s) {
                    List<List<String>> slots = new ArrayList<>();
                    for (Ingredient i : ingredients(s)) slots.add(options(i));
                    ItemStack res = result(r);
                    if (res.isEmpty() || slots.isEmpty() || slots.size() > 9) continue;
                    list.add(Recipe.craft(rid, slots.size() <= 4, id(res.getItem()), res.getCount(), slots));
                    out.recipes.put(rid, r);
                } else if (r instanceof SmeltingRecipe s) {
                    ItemStack res = result(r);
                    if (res.isEmpty()) continue;
                    list.add(Recipe.smelt(rid, id(res.getItem()), options(s.input()), s.cookingTime()));
                    out.recipes.put(rid, r);
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                // a recipe of a kind it can't read: left out
            }
        }
        if (Sources.CARVES) list.add(Sources.CARVE);
        list.addAll(StripYard.recipes());   // (stripped logs and wood: not in the game's recipes, done with an axe in the world)
        // the tool each natural block needs for its drop, as the game decides it
        Map<String, List<String>> toolsFor = new HashMap<>();
        for (Sources.Natural n : nether ? Sources.NETHER : all(Sources.NATURAL, Sources.NETHER)) {
            Block b = block(n.block());
            if (b == null) continue;
            BlockState st = b.defaultBlockState();
            if (!st.requiresCorrectToolForDrops()) continue;
            List<String> tools = new ArrayList<>();
            for (Item it : BuiltInRegistries.ITEM) if (new ItemStack(it).isCorrectToolForDrops(st)) tools.add(id(it));
            toolsFor.put(n.block(), tools);
        }
        Map<String, Integer> fuel = new LinkedHashMap<>();
        var fv = mc.level.fuelValues();
        for (Item it : fv.fuelItems()) fuel.put(id(it), fv.burnDuration(new ItemStack(it)));
        Map<String, mcb.gather.Source> sources = new LinkedHashMap<>(nether ? Sources.nether(toolsFor) : Sources.sources(toolsFor));
        // nothing is taken from mobs (wool is then "can't get", as before) unless -Dmcbc.wool=on
        Sources.mobSwitch(sources, System.getProperty("mcbc.wool", "on"));
        if (!obsidian) sources.remove(Planner.OBSIDIAN);
        if (nether) list.removeIf(r -> sources.containsKey(r.output()));
        if (mcb.gather.Concrete.ON) { var more = mcb.gather.Concrete.recipes(list, true); list.clear(); list.addAll(more); }   // (the recovery rules' planners know them too)
        GameFacts facts = new GameFacts(new Planner(list, sources, fuel));
        facts.list = list; facts.fuel = fuel;
        if (!nether) facts.netherPlanner = new Planner(list, sources, Sources.nether(toolsFor), fuel);   // (only for a build that needs goods of over there)
        facts.withRods = new Planner(list, mcb.gather.BlazeRods.with(sources), fuel);
        if (FASTER_TOOLS && !nether) {   // (over there: a trip carries its tools, and these speeds are of the overworld's blocks)
            facts.planner.digSpeeds = digSpeeds();
            facts.planner.spareTools = SPARE_TOOLS;
        }
        String dump = System.getProperty("mcbc.gatherDump");
        if (dump != null) {
            // (debugging) the planner's whole input, one line each: R id station output count ticks slot;slot (options a,b) / T block tools / F item ticks
            StringBuilder sb = new StringBuilder();
            for (Recipe r : list) {
                List<String> sl = new ArrayList<>();
                for (List<String> s : r.slots()) sl.add(String.join(",", s));
                sb.append("R\t").append(r.id()).append('\t').append(r.station()).append('\t').append(r.output()).append('\t').append(r.count()).append('\t').append(r.ticks()).append('\t').append(String.join(";", sl)).append('\n');
            }
            for (var e : toolsFor.entrySet()) sb.append("T\t").append(e.getKey()).append('\t').append(String.join(",", e.getValue())).append('\n');
            for (var e : fuel.entrySet()) sb.append("F\t").append(e.getKey()).append('\t').append(e.getValue()).append('\n');
            try { java.nio.file.Files.writeString(java.nio.file.Path.of(dump), sb); } catch (java.io.IOException e) { /* debugging only */ }
        }
        facts.recipes.putAll(out.recipes);
        return facts;
    }

    /**
     * The ticks to break each natural block by hand and with each tool that helps (the game's own sum, on the ground and
     * out of the water), and each tool's uses.
     */
    private static DigSpeeds digSpeeds() {
        Map<String, Map<String, Integer>> ticks = new HashMap<>();
        Map<String, Integer> uses = new HashMap<>();
        for (Sources.Natural n : Sources.NATURAL) {
            Block b = block(n.block());
            if (b == null) continue;
            BlockState st = b.defaultBlockState();
            Map<String, Integer> by = new HashMap<>();
            by.put(DigSpeeds.HAND, DigSpeeds.breakTicks(b.defaultDestroyTime(), 1, !st.requiresCorrectToolForDrops()));
            for (Item it : BuiltInRegistries.ITEM) {
                ItemStack s = new ItemStack(it);
                if (s.getMaxDamage() <= 0 || s.getDestroySpeed(st) <= 1) continue;
                by.put(id(it), DigSpeeds.breakTicks(b.defaultDestroyTime(), s.getDestroySpeed(st), !st.requiresCorrectToolForDrops() || s.isCorrectToolForDrops(st)));
                uses.put(id(it), uses(s));
            }
            ticks.put(n.block(), by);
        }
        return new DigSpeeds(ticks, uses);
    }

    /** How many blocks the tool still breaks (a sword wears twice as fast as a pickaxe). */
    static int uses(ItemStack s) {
        Tool t = s.get(DataComponents.TOOL);
        return (s.getMaxDamage() - s.getDamageValue()) / Math.max(1, t == null ? 1 : t.damagePerBlock());
    }

    static List<String> options(Ingredient i) {
        List<String> out = new ArrayList<>();
        i.items().forEach((Holder<Item> h) -> out.add(id(h.value())));
        return out;
    }

    @SuppressWarnings("unchecked")
    static List<Ingredient> ingredients(ShapelessRecipe s) throws ReflectiveOperationException {
        Field f = ShapelessRecipe.class.getDeclaredField("ingredients");
        f.setAccessible(true);
        return (List<Ingredient>) f.get(s);
    }

    /** The item a recipe makes (its "result" field: the game keeps it private). */
    static ItemStack result(net.minecraft.world.item.crafting.Recipe<?> r) throws ReflectiveOperationException {
        for (Class<?> c = r.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField("result");
                f.setAccessible(true);
                Object v = f.get(r);
                if (v instanceof ItemStackTemplate t) return t.create();
                if (v instanceof ItemStack s) return s;
            } catch (NoSuchFieldException e) {
                // look in the superclass
            }
        }
        return ItemStack.EMPTY;
    }
}
