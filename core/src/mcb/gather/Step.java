package mcb.gather;

/** One thing to do next; the executor does the first step of a {@link Plan}, then asks for a new plan. */
public sealed interface Step {
    /** Take {@code count} of {@code item} out of storage (the base's containers or the supply containers). */
    record Take(String item, int count) implements Step {
        @Override public String toString() { return "take " + count + " " + item; }
    }

    /**
     * Break {@code source.blocks()} until {@code count} more of {@code item} are carried (holding one of the tools).
     * {@code anyOf}: the items that count, {@code item} first; more than one when the step feeds a recipe slot that
     * takes any of several kinds (any log for the crafting table's planks): then the source holds the blocks of every
     * kind, and whichever is mined counts. A schematic's own oak planks still make a gather of oak logs only.
     */
    record Gather(String item, int count, Source source, java.util.List<String> anyOf) implements Step {
        public Gather {
            anyOf = anyOf == null || anyOf.isEmpty() ? java.util.List.of(item) : java.util.List.copyOf(anyOf);
            if (!anyOf.get(0).equals(item)) throw new IllegalArgumentException("anyOf must start with " + item + ": " + anyOf);
        }

        public Gather(String item, int count, Source source) { this(item, count, source, null); }

        Gather withCount(int n) { return new Gather(item, n, source, anyOf); }

        /** Whether any kind of {@code anyOf} will do (more than one). */
        public boolean anyKind() { return anyOf.size() > 1; }

        /** "oak_log"; "any_log" when any kind will do and the kinds share a suffix; else "oak_log/spruce_log". */
        public String label() {
            if (!anyKind()) return item;
            String suf = item;
            for (String o : anyOf) while (!o.endsWith(suf)) suf = suf.substring(1);
            int u = suf.indexOf('_');
            return u >= 0 && u < suf.length() - 1 ? "any" + suf.substring(u) : String.join("/", anyOf);
        }

        @Override public String toString() { return "gather " + count + " " + label(); }
    }

    /**
     * Fill {@code count} carried empty buckets into {@code item} (water_bucket: right-click a water source block). Water
     * only so far.
     */
    record Fill(String item, int count) implements Step {
        @Override public String toString() { return "fill " + count + " " + item; }
    }

    /**
     * Get {@code count} obsidian: pour the carried water bucket on a lava pool, take the water back up, mine what the lava
     * became with a carried diamond (or netherite) pickaxe. Obsidian that already stands there counts as well as new. The
     * bucket is kept: the step ends with it carried, filled or not (an empty one is filled again by the next plan). It
     * may end early with fewer: the next plan asks for the rest.
     */
    record Obsidian(int count) implements Step {
        @Override public String toString() { return "make and mine " + count + " obsidian"; }
    }

    /**
     * To the Nether and back for {@code items} (raw item -> count, {@code sources} by item): the portal built and lit
     * if there is none ({@code build}), the far side secured, everything dug near it, and home. One step, for all the
     * plan wants from there; it may bring fewer, the next plan asks for the rest.
     */
    record Trip(java.util.Map<String, Integer> items, java.util.Map<String, Source> sources, boolean build) implements Step {
        public Trip {
            items = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(items));
            sources = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(sources));
        }

        Trip with(Source src, int n) {
            var i = new java.util.LinkedHashMap<>(items);
            var s = new java.util.LinkedHashMap<>(sources);
            i.merge(src.item(), n, Integer::sum);
            s.put(src.item(), src);
            return new Trip(i, s, build);
        }

        @Override public String toString() { return "trip to the nether for " + items + (build ? " (portal first)" : ""); }
    }

    /**
     * Shear {@code entity}s (holding {@code tool}) until {@code count} more of {@code item} are carried: white_wool from
     * sheep with shears, see {@link Sources#ENTITIES}.
     */
    record Hunt(String item, int count, String entity, String tool) implements Step {
        @Override public String toString() { return "shear " + count + " " + item; }
    }

    /**
     * Craft {@code recipe} {@code times} times (at a crafting table unless it fits the 2x2 grid). {@code uses}: what the plan uses up for it
     * (item -> count, all slots together): where a slot takes any of several kinds, which ones. The others may be the goal's, or needed later.
     */
    record Craft(Recipe recipe, int times, java.util.Map<String, Integer> uses) implements Step {
        public Craft { uses = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(uses)); }

        public Craft(Recipe recipe, int times) { this(recipe, times, java.util.Map.of()); }

        @Override public String toString() { return "craft " + recipe.output() + " x" + times + " (" + (recipe.count() * times) + ")"; }
    }

    /** Put {@code times} concrete powder into water one at a time and mine the concrete back with a pickaxe ({@link Concrete}). */
    record Harden(Recipe recipe, int times, java.util.Map<String, Integer> uses) implements Step {
        public Harden { uses = java.util.Map.copyOf(uses); }

        @Override public String toString() { return "set " + times + " " + recipe.output(); }
    }

    /** Strip {@code count} items in the world with an axe ({@link Stripping}): {@code recipe}'s one ingredient becomes its output. */
    record Strip(Recipe recipe, int count) implements Step {
        /** The plain block that is put down. */
        public String from() { return recipe.slots().get(0).get(0); }

        @Override public String toString() { return "strip " + count + " " + from(); }
    }

    /**
     * Smelt {@code times} items with {@code recipe}, burning {@code fuelCount} of {@code fuel}: what the furnaces of this step take at once.
     * {@code uses}: the one kind that goes in. {@code loads}: what goes into each furnace, one load per furnace; all of it is carried when the step starts.
     */
    record Smelt(Recipe recipe, int times, String fuel, int fuelCount, java.util.Map<String, Integer> uses, java.util.List<Load> loads) implements Step {
        /** One furnace's part: at most 64 items and 64 fuel, the fuel rounded up for this furnace alone. */
        public record Load(int items, int fuel) { }

        public Smelt { uses = java.util.Map.copyOf(uses); loads = java.util.List.copyOf(loads); }

        public Smelt(Recipe recipe, int times, String fuel, int fuelCount, java.util.Map<String, Integer> uses) { this(recipe, times, fuel, fuelCount, uses, java.util.List.of(new Load(times, fuelCount))); }

        public Smelt(Recipe recipe, int times, String fuel, int fuelCount) { this(recipe, times, fuel, fuelCount, java.util.Map.of()); }

        /**
         * {@code n} items of {@code ticks} each shared over at most {@code furnaces}, with a fuel that burns {@code burn} ticks. Where that costs no
         * furnace more than 8 items over an even share, each gets as many as burn whole fuel items (8 a coal, 3 for 2 planks), so that nothing is
         * burnt for the rounding.
         */
        static java.util.List<Load> share(int n, int ticks, int burn, int furnaces) {
            int k = Math.max(1, Math.min(furnaces, n)), a = burn, b = ticks;
            while (b != 0) { int r = a % b; a = b; b = r; }
            int whole = burn / a, sets = n / whole, even = (n + k - 1) / k, most = 0;
            int[] items = new int[k];
            for (int i = 0; i < k; i++) items[i] = (sets / k + (i < sets % k ? 1 : 0)) * whole;
            items[k - 1] += n % whole;
            for (int i : items) most = Math.max(most, i);
            if (most > Math.min(64, even + 8)) for (int i = 0; i < k; i++) items[i] = n / k + (i < n % k ? 1 : 0);
            java.util.List<Load> out = new java.util.ArrayList<>();
            for (int i : items) if (i > 0) out.add(new Load(i, (i * ticks + burn - 1) / burn));
            return out;
        }

        @Override public String toString() { return "smelt " + times + " " + recipe.output() + " (fuel " + fuelCount + " " + fuel + (loads.size() > 1 ? ", " + loads.size() + " furnaces" : "") + ")"; }
    }
}
