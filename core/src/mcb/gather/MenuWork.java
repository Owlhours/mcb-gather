package mcb.gather;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.IntPredicate;

/**
 * Which slots the executor clicks to fill a crafting grid or a furnace, and when a craft counts as over. Plain Java, no
 * game: the adapter gives it the open menu as a {@link Menu}.
 */
public final class MenuWork {
    private MenuWork() { }

    /** An open menu: slot numbers are the menu's own, the clicks a player's. */
    public interface Menu {
        int size();
        /** Whether the slot is one of the player's 36 (not the station's, not armour or off hand). */
        boolean own(int slot);
        /** Items in the slot; 0 = empty. */
        int count(int slot);
        /** The kind of item in the slot (planner id); null = empty. */
        String id(int slot);
        /** How many of the item in the slot make a full stack. */
        int max(int slot);
        /** Items on the cursor. */
        int carried();
        /** Whether the furnace burns. */
        boolean lit();
        void left(int slot);
        void right(int slot);
        void quickMove(int slot);
    }

    /** What goes in each cell (one kind a cell, null = empty), and how many crafts at once; 0 = not even one. */
    public record Layout(int times, List<String> kinds) { }

    /**
     * Lays the recipe out with what is carried, as many times as that allows and at most {@code want} (and a full stack per cell). A cell holds
     * one kind, so 9 oak and 7 birch planks are two chests one after the other, not at once. {@code uses}: the kinds and counts the plan takes
     * ({@link Step.Craft#uses}), and nothing else is touched; empty = anything that matches.
     */
    public static <I> Layout layout(Menu menu, List<Optional<I>> cells, int want, Map<String, Integer> uses, BiPredicate<I, Integer> match) {
        Map<String, Integer> have = new LinkedHashMap<>(), slotOf = new LinkedHashMap<>();
        for (String k : uses.keySet()) have.put(k, 0);
        for (int i = cells.size() + 1; i < menu.size(); i++) {
            if (!menu.own(i) || menu.count(i) == 0 || !uses.isEmpty() && !uses.containsKey(menu.id(i))) continue;
            have.merge(menu.id(i), menu.count(i), Integer::sum);
            slotOf.putIfAbsent(menu.id(i), i);
        }
        uses.forEach((k, n) -> have.merge(k, n, Math::min));
        for (int times = Math.min(want, 64); times > 0; times--) {
            Map<String, Integer> left = new LinkedHashMap<>(have);
            List<String> kinds = new ArrayList<>();
            boolean all = true;
            for (Optional<I> c : cells) {
                String kind = null;
                if (c.isPresent()) {
                    for (var e : left.entrySet()) {
                        Integer at = slotOf.get(e.getKey());
                        if (at != null && e.getValue() >= times && menu.max(at) >= times && match.test(c.get(), at)) { kind = e.getKey(); break; }
                    }
                    if (kind == null) { all = false; break; }
                    left.merge(kind, -times, Integer::sum);
                }
                kinds.add(kind);
            }
            if (all) return new Layout(times, kinds);
        }
        return new Layout(0, List.of());
    }

    /** Puts the layout in the grid (slots 1..), right-clicking one at a time from a carried stack. */
    public static String fill(Menu menu, Layout layout) {
        int gridEnd = layout.kinds().size();   // grid slots are 1..gridEnd; result 0
        for (int gi = 0; gi < gridEnd; gi++) {
            String kind = layout.kinds().get(gi);
            if (kind == null) continue;
            int slot = 1 + gi, need = layout.times();
            for (int guard = 0; need > 0 && guard < 36; guard++) {
                int src = source(menu, gridEnd, i -> kind.equals(menu.id(i)));
                if (src < 0) return "ran out of an ingredient while filling the grid";
                menu.left(src);
                int put = Math.min(menu.carried(), need);
                for (int i = 0; i < put; i++) menu.right(slot);
                need -= put;
                if (menu.carried() > 0) menu.left(src);
            }
            if (need > 0) return "could not fill the grid";
        }
        return null;
    }

    /** Puts n of a matching item into one slot of an open menu. */
    static String put(Menu menu, int slot, IntPredicate match, int n) {
        for (int guard = 0; n > 0 && guard < 36; guard++) {
            int src = source(menu, 2, match);
            if (src < 0) return "ran out of an item while loading the furnace";
            menu.left(src);
            int put = Math.min(menu.carried(), n);
            for (int i = 0; i < put; i++) menu.right(slot);
            n -= put;
            if (menu.carried() > 0) menu.left(src);
        }
        return n > 0 ? "could not load the furnace" : null;
    }

    /** A slot of the open menu holding a matching item from the player's own inventory (not the station's slots). */
    static int source(Menu menu, int lastOwnSlot, IntPredicate match) {
        for (int i = lastOwnSlot + 1; i < menu.size(); i++) {
            if (!menu.own(i)) continue;
            if (menu.count(i) > 0 && match.test(i)) return i;
        }
        return -1;
    }

    /**
     * Input (slot 0) and fuel (slot 1) for a smelt of {@code times} into the furnace, on top of what lies in it; {@code input} and {@code fuel}
     * match one kind each (another kind would change places with what is in the slot). When something is missing all of it comes out again:
     * the next plan counts what is carried only.
     */
    public static String load(Menu menu, IntPredicate input, IntPredicate fuel, int times, int fuelCount) {
        String r = put(menu, 0, input, Math.max(0, Math.min(64, times) - menu.count(0)));
        // (a flame still burning is not counted on: it may be the last tick of it. What is too much is taken out at the end)
        if (r == null) r = put(menu, 1, fuel, Math.max(0, Math.min(64, fuelCount) - menu.count(1)));
        if (r != null) empty(menu);
        return r;
    }

    /** Everything out of the furnace: what stays in it is not in the next plan. */
    public static void empty(Menu menu) {
        menu.quickMove(2);
        menu.quickMove(0);
        menu.quickMove(1);
    }

    /**
     * Whether a clicked craft is over: null = not yet, "ok" = done, else why it failed: nothing made in 3
     * seconds and no {@code room} for the result (as "ok" the same craft came again for ever). With room it is a slow server: planned again.
     * {@code empty}: how many crafts in a row gave nothing before this one: ten, and it is not slow but refuses.
     * {@code wait}: ticks since the click; {@code known}:
     * whether the output is an item of this game; {@code before}, {@code now}: how many of it were and are carried.
     */
    public static String craftEnd(int wait, boolean known, int before, int now, boolean room, int empty) {
        if (wait < 6) return null;
        if (known && now <= before) return wait < 60 ? null : !room ? "no room in the inventory for what was crafted" : empty < 10 ? "ok" : "the game gives nothing for this craft";
        return "ok";
    }
}
