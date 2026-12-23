package mcb.gather;

/**
 * When a craft step is over. The clicks are sent in one tick and the server answers later; a step that ends before the
 * answer plans the next round from the old inventory, and the same recipe is crafted twice (the build's planks gone).
 */
public final class CraftWait {
    private CraftWait() {}

    /** Ticks at least (the grid's leftovers come back), ticks for a craft the server answered without a result, and
     *  ticks for a server that has not answered at all (a lag spike: nothing the bot sends meanwhile is read either). */
    public static final int MIN = 6, REFUSED = 60, SILENT = 20 * 30;

    /**
     * @param t        ticks since the clicks
     * @param shown    the result is in the inventory (or there is none to look for)
     * @param answered the server has sent anything for this menu since the clicks (its state id moved: filling the grid
     *                 alone makes the server send the result slot)
     */
    public static boolean over(int t, boolean shown, boolean answered) {
        if (t < MIN) return false;
        return shown || t >= (answered ? REFUSED : SILENT);
    }
}
