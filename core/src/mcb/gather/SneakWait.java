package mcb.gather;

/**
 * A right click on a table, furnace or chest while the player sneaks uses the item in hand instead of opening it: leaf
 * litter went on top of the furnace and "the furnace did not open". Baritone sneaks at the end of a drop, and finishes
 * that movement after it was cancelled, so the click waits until the sneaking is over.
 */
public final class SneakWait {
    private SneakWait() { }

    /** Ticks at most per station or container: then the click is made anyway, with an empty hand if there is room for one. */
    public static final int MOST = 40;

    /** @param waited ticks waited so far, @param sneaking the server counts the player as sneaking */
    public static boolean more(int waited, boolean sneaking) { return sneaking && waited < MOST; }

    /** Whether this is the last tick waited: the hand is emptied now, a tick before the click (with both hands empty the
     *  block opens for a sneaking player too). */
    public static boolean last(int waited) { return waited == MOST; }
}
