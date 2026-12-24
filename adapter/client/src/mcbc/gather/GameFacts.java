package mcbc.gather;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcb.gather.Planner;
import mcb.gather.Recipe;
import mcb.gather.Sources;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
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
    static GameFacts read(Minecraft mc, String[] why) { return read(mc, why, Boolean.getBoolean("mcbc.obsidian")); }

    /** {@code obsidian}: plans may make it on a lava pool. Off for builds until the player says otherwise (-Dmcbc.obsidian=true); a portal's kit may. */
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
        // the tool each natural block needs for its drop, as the game decides it
        Map<String, List<String>> toolsFor = new HashMap<>();
        for (Sources.Natural n : nether ? Sources.NETHER : Sources.NATURAL) {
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
        if (!obsidian) sources.remove(Planner.OBSIDIAN);
        if (nether) list.removeIf(r -> sources.containsKey(r.output()));
        GameFacts facts = new GameFacts(new Planner(list, sources, fuel));
        facts.list = list; facts.fuel = fuel;
        facts.withRods = new Planner(list, mcb.gather.BlazeRods.with(sources), fuel);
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
