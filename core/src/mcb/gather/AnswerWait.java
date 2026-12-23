package mcb.gather;

/**
 * Waits for the server's answer at a raised /tick rate (mcbc.clientRate set). The client then runs several ticks in one
 * frame and handles the server's packets only between frames, so an answer that takes 1-3 client ticks at 1x can take
 * up to {@link #late} ticks more. Every rule here takes that number as {@code late}; with 0 (clientRate unset) it is
 * exactly the fixed-tick rule it replaces.
 */
public final class AnswerWait {
    private AnswerWait() {}

    /** Client ticks vanilla runs in one frame at most (Minecraft.runTick). */
    public static final int FRAME = 10;

    /**
     * The most client ticks from an action to the frame that shows its answer, when client and server are locked
     * together. The server is at most {@code lead} + 1 ticks ahead of the client, reads the packet before its next tick,
     * and the client never passes it by more than 1: lead + 3 ticks until the answer is sent. Then the rest of the
     * client's frame. (Measured: 3-5 on average, 7.3 in the worst run.) Half as much again for safety.
     */
    public static int late(int lead) { return (lead + 3 + FRAME) * 3 / 2; }

    /** What to do about a block the bot put down. */
    public enum Placed { WAIT, YES, NO }

    /**
     * @param t       ticks since the click
     * @param there   the client's world shows the block (at once: the client predicts it)
     * @param settled the server has answered every block click so far: what the client shows is the server's world
     */
    public static Placed placed(int t, boolean there, boolean settled, int late) {
        if (there && (late == 0 || settled)) return Placed.YES;
        if (t <= (settled ? 20 : 20 + late)) return Placed.WAIT;   // (answered and not there: refused, given up as at 1x)
        return there ? Placed.YES : Placed.NO;
    }

    /** A block the bot dug out shows as gone at once (predicted): whether to wait until the server says so too. */
    public static boolean dugPending(int t, boolean settled, int late) { return late > 0 && !settled && t <= 200; }

    /** The own miner broke a block: whether to wait with the look for its drop until the server says so too ({@code n}: ticks
     *  waited for that, from 1). */
    public static boolean dropPending(int n, boolean settled, int late) { return !settled && n <= late; }

    /** A menu is open: whether its contents are there too (they come in a packet of their own). */
    public static boolean filled(boolean arrived, int late) { return late == 0 || arrived; }

    /** The furnace shows no input and no output for the {@code n}th tick in a row (n from 1): whether it is empty, and
     *  not between the two slot updates of one finished item. */
    public static boolean furnaceEmpty(int n, int late) { return n > late; }
}
