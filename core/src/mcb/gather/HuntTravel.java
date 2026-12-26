package mcb.gather;

/**
 * Where a hunt may go, game-free: sheep are looked for in the overworld only, and before it travels it climbs to the
 * surface. It climbs only while it has not yet been on top (a hill or an overhang passed under later is no reason), the
 * column it makes for is forgotten when a sheep or a drop takes over, and it gives up when it gets no higher.
 */
public final class HuntTravel {
    /** This far under the ground over it is underground. */
    public static final int UNDER = 6;

    private final int capTicks, stallTicks;
    private Cell to;
    private boolean done;
    private int ticks, stall, best;

    public HuntTravel(int capTicks, int stallTicks) {
        this.capTicks = capTicks;
        this.stallTicks = stallTicks;
    }

    /** No sheep live outside the overworld, and the nether's "surface" is its roof. */
    public static boolean sheepIn(String dimension) {
        return "minecraft:overworld".equals(dimension);
    }

    /** A tick of travel with the feet at {@code feet} under ground of height {@code top}: where to climb to, or null to travel. */
    public Cell climbTo(Cell feet, int top) {
        if (done) return null;
        if (to == null) {
            if (feet.y() >= top - UNDER) { done = true; return null; }
            to = new Cell(feet.x(), top, feet.z());
            best = feet.y();
            stall = 0;
        }
        if (feet.y() > best) { best = feet.y(); stall = 0; }
        if (feet.y() >= to.y() - 2 || ++ticks > capTicks || ++stall > stallTicks) {
            done = true;
            to = null;
        }
        return to;
    }

    /** Something else took over: the column is not walked back to. */
    public void interrupt() {
        to = null;
    }
}
