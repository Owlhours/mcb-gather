package mcb.gather;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * The game's own recipes for the planner's tests, read from a folder of the game's data ("data/minecraft" as the vanilla data generator or the
 * server jar has it: recipe/*.json, tags/item/*.json). The folder is named by the environment variable MCB_VANILLA_DATA and nothing of it is kept
 * here; without it the tests that need it are skipped. Read the way the client's GameFacts does: shaped, shapeless and smelting recipes, the rest
 * left out; ids without "minecraft:".
 */
final class VanillaBook {
    final List<Recipe> recipes = new ArrayList<>();
    final Map<String, List<String>> tools = new HashMap<>();
    final Map<String, Integer> fuel = new LinkedHashMap<>();
    private final Path data;
    private final Map<String, List<String>> tags = new HashMap<>();

    /** Null when the folder is not given or not there. */
    static VanillaBook load() {
        String d = System.getenv("MCB_VANILLA_DATA");
        if (d == null || !Files.isDirectory(Path.of(d, "recipe"))) return null;
        try {
            return new VanillaBook(Path.of(d));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    Planner planner() { return new Planner(recipes, Sources.sources(tools), fuel); }

    private VanillaBook(Path data) throws IOException {
        this.data = data;
        Map<String, Object> all = new TreeMap<>();
        try (Stream<Path> fs = Files.list(data.resolve("recipe"))) {
            for (Path p : (Iterable<Path>) fs::iterator) {
                String n = p.getFileName().toString();
                if (n.endsWith(".json")) all.put(n.substring(0, n.length() - 5), new Json(Files.readString(p)).value());
            }
        }
        for (var e : all.entrySet()) read(e.getKey(), map(e.getValue()));
        // the pickaxes that get the drop, as the game's block tags have it
        List<String> any = List.of("wooden_pickaxe", "golden_pickaxe", "stone_pickaxe", "copper_pickaxe", "iron_pickaxe", "diamond_pickaxe", "netherite_pickaxe");
        List<String> stone = any.subList(2, any.size());
        for (String b : List.of("stone", "deepslate", "granite", "diorite", "andesite", "tuff", "sandstone", "red_sandstone", "coal_ore", "deepslate_coal_ore")) tools.put(b, any);
        for (String b : List.of("iron_ore", "deepslate_iron_ore", "copper_ore", "deepslate_copper_ore")) tools.put(b, stone);
        // burn times (the game keeps these in code, not in its data)
        burn(300, "#logs_that_burn", "#planks", "#wooden_stairs", "#wooden_trapdoors", "#wooden_pressure_plates", "#wooden_fences", "#fence_gates", "#banners",
            "crafting_table", "bookshelf", "chiseled_bookshelf", "lectern", "jukebox", "chest", "trapped_chest", "barrel", "cartography_table", "fletching_table", "smithing_table", "loom",
            "composter", "note_block", "daylight_detector", "ladder", "bow", "crossbow", "fishing_rod", "#bamboo_blocks");
        burn(1600, "coal", "charcoal");
        burn(16000, "coal_block");
        burn(20000, "lava_bucket");
        burn(2400, "blaze_rod");
        burn(4000, "dried_kelp_block");
        burn(1200, "#boats");
        burn(200, "#wooden_doors", "#signs", "wooden_pickaxe", "wooden_axe", "wooden_shovel", "wooden_hoe", "wooden_sword");
        burn(150, "#wooden_slabs");
        burn(100, "stick", "bowl", "#saplings", "#wooden_buttons", "#wool");
        burn(67, "#wool_carpets");
        burn(50, "bamboo", "scaffolding");
        for (String s : tag("non_flammable_wood")) fuel.remove(s);
    }

    private void burn(int ticks, String... what) throws IOException {
        for (String w : what) for (String i : w.startsWith("#") ? tag(w.substring(1)) : List.of(w)) fuel.put(i, ticks);
    }

    @SuppressWarnings("unchecked") private static Map<String, Object> map(Object o) { return (Map<String, Object>) o; }

    private static String id(Object s) { return ((String) s).replace("minecraft:", ""); }

    private void read(String rid, Map<String, Object> r) throws IOException {
        String type = id(r.get("type"));
        if (type.equals("smelting")) {
            Object t = r.get("cookingtime");
            recipes.add(Recipe.smelt(rid, id(map(r.get("result")).get("id")), options(r.get("ingredient")), t == null ? 200 : ((Double) t).intValue()));
            return;
        }
        List<List<String>> slots = new ArrayList<>();
        boolean hand;
        if (type.equals("crafting_shaped")) {
            Map<String, Object> key = map(r.get("key"));
            List<?> rows = (List<?>) r.get("pattern");
            int w = 0;
            for (Object row : rows) {
                String s = (String) row;
                w = Math.max(w, s.length());
                for (char c : s.toCharArray()) if (c != ' ') slots.add(options(key.get(String.valueOf(c))));
            }
            hand = w <= 2 && rows.size() <= 2;
        } else if (type.equals("crafting_shapeless")) {
            for (Object o : (List<?>) r.get("ingredients")) slots.add(options(o));
            hand = slots.size() <= 4;
        } else return;
        Map<String, Object> res = map(r.get("result"));
        Object n = res.get("count");
        recipes.add(Recipe.craft(rid, hand, id(res.get("id")), n == null ? 1 : ((Double) n).intValue(), slots));
    }

    private List<String> options(Object o) throws IOException {
        if (o instanceof List<?> l) {
            Set<String> out = new LinkedHashSet<>();
            for (Object x : l) out.addAll(options(x));
            return List.copyOf(out);
        }
        String s = (String) o;
        return s.startsWith("#") ? tag(id(s.substring(1))) : List.of(id(s));
    }

    private List<String> tag(String name) throws IOException {
        List<String> t = tags.get(name);
        if (t != null) return t;
        Set<String> out = new LinkedHashSet<>();
        Path p = data.resolve("tags/item/" + name + ".json");
        if (!Files.exists(p)) throw new IOException("no item tag " + name);
        for (Object v : (List<?>) map(new Json(Files.readString(p)).value()).get("values")) {
            String s = v instanceof Map<?, ?> m ? (String) m.get("id") : (String) v;
            if (s.startsWith("#")) out.addAll(tag(id(s.substring(1)))); else out.add(id(s));
        }
        t = List.copyOf(out);
        tags.put(name, t);
        return t;
    }

    /** As much JSON as the game's data files use. */
    private static final class Json {
        private final String s;
        private int i;

        Json(String s) { this.s = s; }

        private char next() { while (Character.isWhitespace(s.charAt(i))) i++; return s.charAt(i); }

        Object value() {
            char c = next();
            if (c == '"') return string();
            if (c == '{') {
                Map<String, Object> m = new LinkedHashMap<>();
                i++;
                while (next() != '}') {
                    String k = string();
                    if (next() != ':') throw new IllegalStateException("at " + i);
                    i++;
                    m.put(k, value());
                    if (next() == ',') i++;
                }
                i++;
                return m;
            }
            if (c == '[') {
                List<Object> l = new ArrayList<>();
                i++;
                while (next() != ']') { l.add(value()); if (next() == ',') i++; }
                i++;
                return l;
            }
            int a = i;
            while (i < s.length() && ",]} \n\r\t".indexOf(s.charAt(i)) < 0) i++;
            String t = s.substring(a, i);
            return switch (t) { case "true" -> true; case "false" -> false; case "null" -> null; default -> Double.valueOf(t); };
        }

        private String string() {
            next();
            StringBuilder b = new StringBuilder();
            for (i++; s.charAt(i) != '"'; i++) {
                if (s.charAt(i) == '\\') {
                    i++;
                    if (s.charAt(i) == 'u') { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; }
                    else b.append(s.charAt(i));
                } else b.append(s.charAt(i));
            }
            i++;
            return b.toString();
        }
    }
}
