package mcb.gather.recover;

/**
 * Notices a run that gets nowhere within a step: up and down in the water, against a wall, for minutes. {@link Progress} counts rounds and does not
 * see it, since no round ends. Asked now and then with the work left ({@link Progress#left}); that has to fall below its lowest so far at least once
 * in {@link #LONG} ms. With nothing left (the way home) it says nothing. It only reports.
 */
public final class Standstill {
    public static final long LONG = 5 * 60_000L;

    private double best = Double.POSITIVE_INFINITY;
    private long at;

    /** True once when the work left has not fallen for {@link #LONG} (and again after as long again). {@code now}: the run's clock, in ms. */
    public boolean seen(double left, long now) {
        if (left < best - 1e-6) { best = left; at = now; return false; }
        if (left <= 0 || now - at < LONG) return false;
        at = now;
        return true;
    }
}
