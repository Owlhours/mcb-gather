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
     * Craft {@code recipe} {@code times} times (at a crafting table unless it fits the 2x2 grid). {@code uses}: what the plan uses up for it
     * (item -> count, all slots together): where a slot takes any of several kinds, which ones. The others may be the goal's, or needed later.
     */
    record Craft(Recipe recipe, int times, java.util.Map<String, Integer> uses) implements Step {
        public Craft { uses = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(uses)); }

        public Craft(Recipe recipe, int times) { this(recipe, times, java.util.Map.of()); }

        @Override public String toString() { return "craft " + recipe.output() + " x" + times + " (" + (recipe.count() * times) + ")"; }
    }

    /** Smelt {@code times} items with {@code recipe}, burning {@code fuelCount} of {@code fuel}: one load of the furnace. {@code uses}: the one kind that goes in. */
    record Smelt(Recipe recipe, int times, String fuel, int fuelCount, java.util.Map<String, Integer> uses) implements Step {
        public Smelt { uses = java.util.Map.copyOf(uses); }

        public Smelt(Recipe recipe, int times, String fuel, int fuelCount) { this(recipe, times, fuel, fuelCount, java.util.Map.of()); }

        @Override public String toString() { return "smelt " + times + " " + recipe.output() + " (fuel " + fuelCount + " " + fuel + ")"; }
    }
}
