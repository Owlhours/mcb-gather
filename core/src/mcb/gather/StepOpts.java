package mcb.gather;

import java.util.List;

/** The step clock's settings; its options in one word ({@code lead:2,fps:50,lockstep:1}): a part that is not understood is left out, it
 *  must not stop the game from starting. */
public final class StepOpts {
    private StepOpts() { }

    static final List<String> KEYS = List.of("lead", "fps", "lockstep");

    /** Whether the client keeps in step with its integrated server: {@code mcbc.clientRate}, or if that is not set the
     *  environment's MCBC_CLIENT_RATE, is lock or step (read as ClientRate does). */
    public static boolean stepMode(String property, String env) {
        String mode = property == null || property.isEmpty() ? env : property;
        return "lock".equals(mode) || "step".equals(mode);
    }

    /** The value of {@code key}, or {@code def}. */
    public static int get(String opts, String key, int def) {
        if (opts != null) for (String s : opts.split(",")) if (s.strip().startsWith(key + ":") && number(s)) return value(s);
        return def;
    }

    /** Frames a second for a server at {@code rate} ticks a second: {@code set}, or if that is 0 half the rate, rounded up,
     *  so no more than two ticks a frame. At most 250: the game takes 260 and up for no limit. */
    public static int frames(int set, float rate) { return set > 0 ? set : Math.min(250, (int) Math.ceil(rate / 2)); }

    /** The parts that mean nothing, for a warning; empty if there are none. */
    public static String unknown(String opts) {
        StringBuilder b = new StringBuilder();
        if (opts != null) for (String s : opts.split(",")) {
            String p = s.strip();
            if (!p.isEmpty() && !(number(p) && KEYS.contains(p.substring(0, p.indexOf(':'))))) b.append(b.isEmpty() ? "" : ", ").append(p);
        }
        return b.toString();
    }

    private static boolean number(String s) { return s.strip().matches("[a-z]+:\\s*-?\\d{1,6}"); }

    private static int value(String s) { return Integer.parseInt(s.substring(s.indexOf(':') + 1).strip()); }
}
