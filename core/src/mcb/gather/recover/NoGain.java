package mcb.gather.recover;

import java.util.Set;
import java.util.TreeSet;

/**
 * The end of a run that gets nowhere whatever its ways on ({@link Recovery}) say: each of those has its own count and time, this one holds for all
 * of them together and for what they do not see (a step that says "ok" and changes nothing). Asked at the start of every round with the work left
 * ({@link Progress#left}). Only a new lowest of that starts the counts again, for the rounds also something set aside that was not before.
 */
public final class NoGain {
    /** Rounds, time at work (ms), and times it came home short of something, without getting any further. */
    public static final int ROUNDS = 40, SHORT = 8;
    public static final long MS = 60 * 60_000L;

    private double best = Double.POSITIVE_INFINITY;
    private long at = -1;
    private int rounds, homes;
    private final Set<String> aside = new TreeSet<>();

    /** A round begins: why the run is to end, or null. {@code now}: the run's clock, in ms. */
    public String round(double left, Set<String> without, long now) {
        if (at < 0) at = now;
        if (left < best - 1e-6) { best = left; at = now; rounds = homes = 0; aside.clear(); }
        if (aside.addAll(without)) rounds = 0;
        if (++rounds > ROUNDS) return "got no further in " + ROUNDS + " rounds";
        if (now - at > MS) return "got no further in " + MS / 60_000 + " minutes";
        return homes >= SHORT ? "came home short " + SHORT + " times and got no further" : null;
    }

    /** It came home and something was missing again. */
    public void homeShort() { homes++; }

    /** Another goal, or everything is to be got again (a death): counted from here. */
    public void restart() { best = Double.POSITIVE_INFINITY; at = -1; rounds = homes = 0; aside.clear(); }
}
