package mcbc.gather;

import java.util.Locale;

/** Which walker and miner this game runs with, fixed when it starts: {@code -Dmcbc.ownWalk} (MCBC_OWN_WALK; default off: Baritone walks and mines) and
 *  {@code -Dmcbc.ownMine} (MCBC_OWN_MINE; default off). In a class of its own so that the run's log line can name them. */
public final class OwnModes {
    private OwnModes() { }

    static final String WALK_DEFAULT = "off", MINE_DEFAULT = "off";
    static final String WALK = mode("mcbc.ownWalk", "MCBC_OWN_WALK", WALK_DEFAULT), MINE = mode("mcbc.ownMine", "MCBC_OWN_MINE", MINE_DEFAULT);

    static String mode(String prop, String env, String def) {
        return System.getProperty(prop, System.getenv().getOrDefault(env, def)).toLowerCase(Locale.ROOT);
    }

    /** For the run's log line: {@code own_walk=on own_mine=off}. */
    public static String line() { return "own_walk=" + WALK + " own_mine=" + MINE; }
}
