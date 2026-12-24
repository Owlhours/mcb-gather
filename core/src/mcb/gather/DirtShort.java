package mcb.gather;

import java.util.List;

/**
 * The temporary blocks of a gather run when getting them fails, without the game: what the client's GatherRun does
 * after a step that failed ({@link TempBlocks} chooses the kind). Kinds are item ids without the namespace.
 */
public final class DirtShort {
    private DirtShort() {}

    /** Temporary blocks in the goal, and what the builder asks for before it starts, where nobody has counted what the build needs. */
    public static final int COUNT = 32;

    /**
     * The fewest temporary blocks a run goes on with when it cannot get dirt and cobblestone cannot stand in. (In the
     * recorded runs no failed one needed less than 24 except one with 12: 16 and 24 save the same eight of
     * nine. The most temporary blocks seen standing at once: 12 on one build, 21 on another.) A build that runs out goes on
     * without them and may leave cells out.
     */
    public static final int LEAST = 24;

    public enum What {
        /** Plan the next round as usual. */
        PLAN_AGAIN,
        /** The temporary blocks are cobblestone from now on. */
        COBBLESTONE,
        /** The dirt goal is what is carried: the build starts with fewer temporary blocks. From the first failed round on. */
        FEWER,
        /** The same failure thrice: the run ends. */
        END
    }

    /** Whether the run plans again in place of acting on {@code after}. */
    public static boolean waits(After after, int sameFailures) { return after.what() != What.FEWER && sameFailures < 3; }

    /**
     * {@code dirtGoal}: the goal's dirt from now on. {@code temp}: the temporary blocks the builder is to ask for
     * before it starts (lower than before only with {@link What#FEWER}).
     */
    public record After(What what, int dirtGoal, int temp) {}

    /**
     * After a failed step. {@code item}: what the failed round gathered (null: it was not a gather). {@code tempNow}:
     * the temporary kind the run is on (null: not chosen). {@code sameFailures}: how often in a row this failure has
     * come, this time included. {@code dirtGoal}, {@code dirt}: the goal's dirt and the dirt carried. {@code temp}:
     * what the builder asks for by now (the build's number, or what an earlier {@link What#FEWER} said).
     */
    public static After failedRound(String item, List<String> tempKinds, String tempNow, int sameFailures, int dirtGoal, int dirt, int temp) {
        boolean dirtRound = "dirt".equals(item) && !"cobblestone".equals(tempNow) && tempKinds != null;
        if (dirtRound && tempKinds.contains("cobblestone")) return new After(What.COBBLESTONE, dirtGoal, temp);
        // Enough to build with: at once, not after two more rounds (seen: thousands of ticks for one more, with enough carried).
        // A build that uses cobblestone: the builder takes none of it as temporary blocks, however much is carried.
        // What the goal has beyond the builder's temp (dirt for farmland, a pillar up to the site) is not to be
        // had from these. (Where dirt is no temporary kind, all of the goal's dirt is the build's.)
        int spare = dirt - Math.max(0, dirtGoal - temp);
        if (dirtRound && tempKinds.contains("dirt") && dirt < dirtGoal && spare >= LEAST) return new After(What.FEWER, dirt, spare);
        return new After(sameFailures < 3 ? What.PLAN_AGAIN : What.END, dirtGoal, temp);
    }
}
