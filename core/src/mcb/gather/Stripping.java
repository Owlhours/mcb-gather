package mcb.gather;

import java.util.ArrayList;
import java.util.List;

/**
 * Stripped logs and wood: no recipe makes them from nothing, the player strips them in the world (put the plain block
 * down, use an axe on it, break it, pick it up). To the planner each is a recipe of one ingredient at the
 * {@link Recipe.Station#STRIP} station; the plan's step is {@link Step.Strip}. The overworld woods and the bamboo block;
 * nether stems are not covered.
 */
public final class Stripping {
    private Stripping() { }

    /** Any one of these strips. */
    public static final List<String> AXES = List.of("wooden_axe", "stone_axe", "copper_axe", "iron_axe", "golden_axe", "diamond_axe", "netherite_axe");

    public static final List<String> WOODS = List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak");

    /** What one strip costs, in the planner's units (crafts): place, strip, break, pick up. */
    static final double COST = 1.0;

    public static List<Recipe> recipes() {
        List<Recipe> out = new ArrayList<>();
        for (String w : WOODS) {
            out.add(recipe(w + "_log"));
            out.add(recipe(w + "_wood"));
        }
        out.add(recipe("bamboo_block"));
        return out;
    }

    private static Recipe recipe(String plain) {
        return new Recipe("mcbc:strip/" + plain, Recipe.Station.STRIP, "stripped_" + plain, 1, List.of(List.of(plain)), 0);
    }
}
