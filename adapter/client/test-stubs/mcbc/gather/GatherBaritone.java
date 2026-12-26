package mcbc.gather;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

/** Tests only: stands in for the real class (first on the class path), so no Baritone runs. It walks nowhere and notes what it was asked. */
final class GatherBaritone {
    static boolean mayBreak, mayPlace, walking;
    static final List<String> calls = new ArrayList<>();
    /** Where a walk to a block or a spot puts the player at once (null: it stands still). */
    static java.util.function.Consumer<BlockPos> walk;

    private GatherBaritone() { }

    /** The blocks the last mine was told to leave alone. */
    static Set<BlockPos> never;

    static void mine(List<Block> blocks) { mine(blocks, Set.of()); }
    static boolean mine(List<Block> blocks, Set<BlockPos> never) { calls.add("mine"); GatherBaritone.never = never; return true; }
    static void getTo(BlockPos p) { calls.add("getTo " + p.toShortString()); if (walk != null) walk.accept(p); }
    static void walkXZ(int x, int z) { calls.add("walkXZ"); }
    static void rules(boolean b, boolean p) { mayBreak = b; mayPlace = p; }
    static boolean mining() { return false; }
    static void runAwayFrom(BlockPos p, int dist) { calls.add("run"); }
    static int lowest(List<Block> blocks) { return Integer.MIN_VALUE; }
    static void walkNear(BlockPos p, int range) { calls.add("walkNear"); if (walk != null) walk.accept(p); }
    static boolean pathing() { return false; }
    static boolean walking() { return walking; }
    static void allowPlace(boolean on) { }
    static void throwaway(List<Item> items) { }
    static void cancel() { }
    static boolean held;
    static void hold(boolean on) { held = on; }

    static final class Saved {
        static Saved apply(List<Block> keep) { return new Saved(); }
        void restore() { calls.add("restore"); }
    }
}
