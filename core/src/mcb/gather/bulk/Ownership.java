package mcb.gather.bulk;

import java.util.Map;

/**
 * Whose a container is: the one question bulk gathering asks before it takes from, fills or breaks a container the
 * ledger or its own run says is the bot's. A player's containers stay untouched, so an answer in doubt is a no.
 * Today {@link Proof} answers from what the bot itself can see; a list of the world's containers and their owners,
 * under the same key, is to replace it.
 */
public interface Ownership {
    /**
     * The container now, against what the bot knows of it. {@code key} is the ledger's ("dim@x,y,z"); {@code kind} and
     * {@code left} are the block kind and the plain items the bot last left in it; {@code kindNow}, {@code joined} (half
     * of a double chest), {@code found} (the plain items) and {@code foreign} (slots with anything else: named things,
     * filled boxes) are what is seen now; {@code watched}: the run has had it since it put it down, with no break.
     */
    record Container(String key, String kind, String kindNow, boolean joined, Map<String, Integer> left, Map<String, Integer> found, int foreign, boolean watched) { }

    /** Null: the bot may use it. Else why that cannot be told, for the player. */
    String doubt(Container c);
}
