package mcb.gather.recover;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** Every run that gets nowhere ends, by rounds, by time or by coming home short; one that gets on does not. */
class NoGainTest {
    @Test void roundsWithoutGainEnd() {
        NoGain n = new NoGain();
        for (int i = 0; i < NoGain.ROUNDS; i++) assertNull(n.round(5, Set.of(), i));
        assertTrue(n.round(5, Set.of(), 99).contains("40 rounds"));
    }

    @Test void nothingLeftToDoIsNoGainEither() {
        NoGain n = new NoGain();
        int i = 0;
        while (n.round(0, Set.of(), i) == null) assertTrue(++i <= NoGain.ROUNDS);
    }

    @Test void aGainStartsTheCountsAgain() {
        NoGain n = new NoGain();
        for (int i = 0; i < 1000; i++) assertNull(n.round(5000 - i / 10, Set.of(), i * 60_000L));
    }

    @Test void whatIsNewlySetAsideGivesMoreRoundsButNoMoreTimeAndOnlyOnce() {
        NoGain n = new NoGain();
        for (int i = 0; i < 5 * NoGain.ROUNDS; i++) assertNull(n.round(5, Set.of("i" + i / NoGain.ROUNDS), 0), "round " + i);
        assertNotNull(n.round(5, Set.of("i0"), 0), "known by now");
        n = new NoGain();
        assertNull(n.round(5, Set.of(), 0));
        assertTrue(n.round(5, Set.of("sand"), NoGain.MS + 1).contains("60 minutes"));
    }

    @Test void comingHomeShortHasItsCount() {
        NoGain n = new NoGain();
        for (int i = 0; i < NoGain.SHORT; i++) { assertNull(n.round(0, Set.of(), 0)); n.homeShort(); }
        assertTrue(n.round(0, Set.of(), 0).contains("came home short 8 times"));
    }

    @Test void afterARestartItCountsAfresh() {
        NoGain n = new NoGain();
        assertNull(n.round(1, Set.of(), 0));
        n.restart();
        assertNull(n.round(500, Set.of(), 2 * NoGain.MS));
    }
}
