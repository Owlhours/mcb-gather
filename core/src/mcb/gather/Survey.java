package mcb.gather;

import java.util.Map;
import java.util.function.Supplier;

/** How long what the survey of the base's containers saw is held to be true. */
public final class Survey {
    private Survey() { }

    /**
     * The last survey is shown again instead of walking round the containers: made with the same radius, from within 16
     * blocks of here, less than 5 minutes ago. {@code unread}: its containers neither looked into nor skipped: a survey
     * broken off by a key press is not the whole base, neither what it holds nor where the guard keeps the bot from breaking.
     */
    public static boolean reusable(boolean sameRadius, long ageMs, double distSqr, int unread) {
        return sameRadius && ageMs <= 5 * 60_000 && distSqr <= 16 * 16 && unread == 0;
    }

    /**
     * A registered supply container's contents, null = not known: {@code known} when the bot has {@code read} it itself (what the client has
     * {@code seen} lags behind the bot's own takes), else what was seen.
     */
    public static <I> Map<I, Integer> supply(Map<I, Integer> known, boolean read, Supplier<Map<I, Integer>> seen) {
        return read ? known : seen.get();
    }
}
