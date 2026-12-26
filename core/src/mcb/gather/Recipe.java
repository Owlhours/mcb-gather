package mcb.gather;

import java.util.List;

/**
 * One way the game turns items into an item, as the game itself lists it (the adapter reads the recipes from the
 * running game; nothing here is typed in by hand). Items are plain ids ("minecraft:oak_planks" or "oak_planks"; the
 * planner never looks inside them).
 *
 * @param id      the game's recipe id (the executor looks the real recipe up by it)
 * @param station where it is made: the inventory's 2x2 grid, a crafting table, a furnace, or (CARVE) the ground: set down there and cut with shears, or water ({@link Concrete})
 * @param output  the item made
 * @param count   how many one craft (or one smelt) makes
 * @param slots   one entry per filled input slot: the items that slot accepts (any one of them)
 * @param ticks   for a furnace recipe, the game ticks one item takes (200 in vanilla); 0 otherwise
 */
public record Recipe(String id, Station station, String output, int count, List<List<String>> slots, int ticks) {
    public enum Station { HAND, TABLE, FURNACE, CARVE, WATER, /** in the world, with an axe ({@link Stripping}) */ STRIP }

    public Recipe {
        slots = List.copyOf(slots);
        if (count < 1) throw new IllegalArgumentException("count " + count);
    }

    /** A crafting recipe; {@code fitsHand} = it fits the inventory's 2x2 grid. */
    public static Recipe craft(String id, boolean fitsHand, String output, int count, List<List<String>> slots) {
        return new Recipe(id, fitsHand ? Station.HAND : Station.TABLE, output, count, slots, 0);
    }

    /** No recipe of the game's: {@code input} set down, cut with {@link Sources#SHEARS} and broken again. */
    public static Recipe carve(String id, String output, String input) {
        return new Recipe(id, Station.CARVE, output, 1, List.of(List.of(input)), 0);
    }

    public static Recipe smelt(String id, String output, List<String> input, int ticks) {
        return new Recipe(id, Station.FURNACE, output, 1, List.of(input), ticks <= 0 ? 200 : ticks);
    }
}
