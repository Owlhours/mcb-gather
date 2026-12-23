package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Each rule lasts as long in game time in step mode at /tick rate 100 as at 20 (where the wall clock and the game agree). */
class GameTimersTest {
    @ParameterizedTest @ValueSource(floats = {20, 100})
    void theSurveyIsCurrentForFiveMinutesOfTheGame(float rate) {
        Sim s = Sim.at(rate);
        var survey = new GameTimers.Survey(s.clock);
        s.run(299_000);
        assertTrue(survey.fresh());
        s.run(2_000);
        assertFalse(survey.fresh());
    }

    @ParameterizedTest @ValueSource(floats = {20, 100})
    void fleeingCountsTenMinutesOfTheGame(float rate) {
        Sim s = Sim.at(rate);
        var flee = new GameTimers.Flee(s.clock);
        for (int i = 1; i <= 6; i++) { assertEquals(i, flee.again()); s.run(110_000); }   // (the last at 9:10)
        assertEquals(1, flee.again());   // 11 minutes after the first
        s.run(590_000);
        assertEquals(2, flee.again());
    }

    /** The longest search seen took 52 s of wall time: 5,200 ticks at rate 100, 1,040 at 20. */
    @Test void aSlowTreeSearchIsWaitedForAtAnyRate() {
        assertFalse(GameTimers.scanTooLong(5_200, 52_000_000_000L));
        assertFalse(GameTimers.scanTooLong(1_040, 52_000_000_000L));
        assertTrue(GameTimers.scanTooLong(1_821, 91_000_000_000L));
        assertTrue(GameTimers.scanTooLong(9_100, 91_000_000_000L));
    }

    /** A later search of 30 s of wall time: 3000 ticks in step mode at rate 100, of which the step pays for 600. */
    @Test void aLaterTreeSearchCostsTheStepItsWallTime() {
        assertEquals(2_400, GameTimers.scanCredit(3_000, 150_000, 30_000_000_000L));
        assertEquals(600, GameTimers.scanCredit(1_200, 60_000, 30_000_000_000L));     // 40 ticks a second
        assertEquals(0, GameTimers.scanCredit(300, 15_000, 30_000_000_000L));         // 10: slower than 20 costs no more than its ticks
        assertEquals(400, GameTimers.scanCredit(1_000, 150_000, 30_000_000_000L));    // never more than the step's own ticks
    }

    /** At 20 ticks a second nothing changes, though the ticks waited and the wall time never agree to the ms. */
    @Test void aLaterTreeSearchCreditsNothingOutsideStepMode() {
        for (int perTick : new int[] {0, 5, 45, 49, 50, 51, 200}) {   // (a burst of catch-up ticks, Timer, a slow client)
            Sim s = Sim.at(20);
            long game = s.clock.ms(), wall = s.wall;
            for (int n = 1; n <= 400; n++) {
                s.ticks(1, perTick);
                assertEquals(0, GameTimers.scanCredit(n, s.clock.ms() - game, (s.wall - wall) * 1_000_000 - 1));   // (one just short of a ms)
            }
        }
    }
}
