package mcb.gather;

import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.ObjIntConsumer;
import java.util.function.ToIntFunction;

/** Loading up from storage: what is taken out of an open container, when the load is over, and the hand to open the next one with. */
public final class HaulLoad {
    private HaulLoad() { }

    /** Moves up to n of the item from the open container to the inventory; returns how many went. */
    public interface Mover<I> { int move(I item, int n); }

    /**
     * How many slots a load leaves empty: one when it goes into chests ({@code toChests}), to open them with an empty hand, unless something on
     * the hotbar will do ({@code tool}: an item a click can't put down), or this is the last free slot and nothing goes on the stacks carried ({@code topUp}; then nothing could be taken at all).
     */
    public static int keep(boolean toChests, boolean tool, int freeSlots, int topUp) { return toChests && !tool && (freeSlots > 1 || topUp > 0) ? 1 : 0; }

    /** How many of an item fit when {@code keep} slots are to stay empty: {@code topUp} on the stacks carried, and {@code max} a slot. */
    public static int room(int topUp, int freeSlots, int max, int keep) { return topUp + Math.max(0, freeSlots - keep) * max; }

    /** Takes {@code mine} out of the open container ({@code inBox}: what it holds), {@code room} at most. True when the inventory took no more. */
    public static <I> boolean take(Map<I, Integer> mine, ToIntFunction<I> inBox, ToIntFunction<I> room, Mover<I> mover, ObjIntConsumer<I> took) {
        boolean full = false;
        for (var e : mine.entrySet()) {
            int k = Math.min(e.getValue(), inBox.applyAsInt(e.getKey()));
            if (k <= 0) continue;
            int fits = Math.min(k, room.applyAsInt(e.getKey())), got = fits <= 0 ? 0 : mover.move(e.getKey(), fits);
            if (got > 0) took.accept(e.getKey(), got);
            if (got < k) full = true;
        }
        return full;
    }

    /** No more containers for this load: it goes to the build site now. {@code keep}: the slots that stay empty (1 when chests are to be opened there). */
    public static boolean over(boolean full, int freeSlots, int keep) { return full || freeSlots <= keep; }

    /**
     * The inventory slot to open a container with: the hotbar slot (0-8) to select, or a main slot (9-35), empty, to swap
     * with the selected one; -1 when there is none. {@code safe}: an empty slot, or an item a click cannot put down.
     */
    public static int hand(int selected, boolean ownMenu, IntPredicate empty, IntPredicate safe) {
        if (safe.test(selected)) return selected;
        for (int i = 0; i < 9; i++) if (empty.test(i)) return i;
        if (ownMenu) for (int i = 9; i < 36; i++) if (empty.test(i)) return i;
        for (int i = 0; i < 9; i++) if (safe.test(i)) return i;
        return -1;
    }
}
