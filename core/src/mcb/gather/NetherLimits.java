package mcb.gather;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import mcb.game.GameClock;

/**
 * What a gather in the Nether may do: how far from the portal, how long, what it leaves alone, and when it goes home with what it has. One per
 * trip, made when the shell round the portal stands. No game: the client says how things are.
 */
public final class NetherLimits {
    /** Never farther than this from the portal; blocks are taken up to {@link #TAKE} from it, for the way round to them. */
    public static final int LEASH = 64, TAKE = 56;
    /** Fewer blast-proof blocks than this: home (the tunnel, a frame to close again, lava). */
    public static final int BLOCKS = 48;
    public static final long MAX_MS = 600_000;
    /** The flight from lava or fire that is the last one, and how far from what it fled from blocks are left alone. */
    public static final int FLIGHTS = 3, LAVA_KEEP = 12;
    /** Nearer than this to a fortress or bastion: home. */
    public static final int FORT = 16;
    /** The lava sea is at 31. */
    public static final int LOWEST = 40;
    /** ... but for goods that lie low by nature it digs down to here: magma block and soul sand lie between the sea and 40, and it
     *  walked about above them until lava sent it home (simulated: one land each 0 of 3, at 33 3 of 3). */
    public static final int LOWEST_FOR_LOW = 33;
    private static final java.util.Set<String> LIES_LOW = java.util.Set.of("magma_block", "soul_sand", "soul_soil");
    private int lowest = LOWEST;

    /** What the trip is after: with any good that lies low among it, the floor is {@link #LOWEST_FOR_LOW}. */
    public NetherLimits after(java.util.Collection<String> goods) {
        lowest = goods.stream().anyMatch(LIES_LOW::contains) ? LOWEST_FOR_LOW : LOWEST;
        return this;
    }
    /** What the shell and the ways take of the pickaxes, on top of the blocks asked for. */
    private static final int OTHER_BREAKS = 120;

    private final GameClock clock;
    private final long since;
    private final Cell portal;
    private int flights, spot;
    /** (Baritone asks {@link #leaveOut} from a thread of its own) */
    private final List<Cell> fled = new CopyOnWriteArrayList<>();

    /** The gather starts now, at this portal. */
    public NetherLimits(GameClock clock, Cell portal) { this.clock = clock; this.since = clock.ms(); this.portal = portal; }

    // ---- before the trip

    /** Why {@code item} is not to be had this way, or null. */
    public static String refusal(String item) {
        List<String> can = new ArrayList<>();
        String drops = null;
        for (Sources.Natural n : Sources.NETHER) { can.add(n.drops()); if (n.block().equals(item) && !n.drops().equals(item)) drops = n.drops(); }
        if (can.contains(item)) return null;
        String why = drops != null ? "it drops " + drops + ": ask for that" : Sources.MOB.contains(item) ? "it needs mobs" : Sources.OTHER_DIMENSION.contains(item) ? "not a block it digs there"
            : Sources.NATURAL.stream().anyMatch(n -> n.drops().equals(item)) ? "the overworld has it" : "not a block of the Nether";
        return "can't gather " + item + " in the Nether (" + why + "); it can: " + String.join(", ", can);
    }

    /** What a pickaxe with {@code left} of {@code max} uses is still good for: worn to under 15 % it counts for nothing. */
    public static int uses(int left, int max) { return Math.max(0, left - (max * 15 + 99) / 100); }

    /** Uses the pickaxes have to have for {@code count} of the item. */
    public static int usesNeeded(String item, int count) {
        for (Sources.Natural n : Sources.NETHER) if (n.drops().equals(item)) return OTHER_BREAKS + (int) Math.ceil(count / n.perBlock());
        return OTHER_BREAKS + count;
    }

    // ---- on it

    /** It walks away from lava or fire here. */
    public void fled(int x, int y, int z) { flights++; fled.add(new Cell(x, y, z)); }

    private static long d2(Cell a, double x, double y, double z) { return (long) Math.ceil((a.x() - x) * (a.x() - x) + (a.y() - y) * (a.y() - y) + (a.z() - z) * (a.z() - z)); }

    /** A block that is not taken: too far from the portal, too near the lava sea, or near lava it fled from. Any thread. */
    public boolean leaveOut(int x, int y, int z) {
        if (d2(portal, x, y, z) > TAKE * TAKE || y < Math.min(lowest, portal.y() - 1)) return true;
        for (Cell c : fled) if (d2(c, x, y, z) <= LAVA_KEEP * LAVA_KEEP) return true;
        return false;
    }

    /**
     * Why it is time to go home, or null: the player at (x, y, z), {@code blocks} blast-proof ones carried, {@code uses} left in the pickaxes
     * ({@link #uses}), room for so many more of the item, a fortress or bastion within {@link #FORT}.
     */
    public String home(double x, double y, double z, int blocks, int uses, int room, boolean fort) {
        if (fort) return "a fortress or bastion within " + FORT + " blocks";
        if (flights >= FLIGHTS) return "lava or fire next to the bot " + flights + " times";
        if (d2(portal, x, y, z) > LEASH * LEASH) return "more than " + LEASH + " blocks from the portal";
        if (blocks < BLOCKS) return "only " + blocks + " blast-proof blocks left";
        if (uses <= 0) return "the last pickaxe is nearly worn";
        if (clock.ms() - since >= MAX_MS) return MAX_MS / 60_000 + " minutes outside the shell";
        if (room <= 0) return "the inventory is full";
        return null;
    }

    /** With none of the blocks in sight: the next place to look from (at the portal's height), or null after the last. */
    public Cell nextSpot() {
        if (spot >= 6) return null;
        double a = spot++ * Math.PI / 3;
        return new Cell(portal.x() + (int) Math.round(Math.cos(a) * 36), portal.y(), portal.z() + (int) Math.round(Math.sin(a) * 36));
    }
}
