package mcbc;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Field;
import java.util.concurrent.Semaphore;
import org.junit.jupiter.api.Test;

/**
 * A stopped bot thread ends with the one turn the stop gives it, also when its code ticks again on the way out (the meal's finally:
 * let go of use, tick). It waited for a turn nobody gave: the game thread blocked 3 s while mobs struck, the thread stayed for ever.
 */
class StopTurnTest {
    @Test
    void aStoppedThreadThatTicksInItsFinallyStillEnds() throws Exception {
        Field u = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        u.setAccessible(true);
        // (no game here: a client without its constructor, only the turn taking)
        LocalClient c = (LocalClient) ((sun.misc.Unsafe) u.get(null)).allocateInstance(LocalClient.class);
        for (String name : new String[] {"botTurn", "gameTurn"}) {
            Field f = LocalClient.class.getDeclaredField(name);
            f.setAccessible(true);
            f.set(c, new Semaphore(0));
        }
        Thread bot = new Thread(() -> {
            try {
                c.awaitFirstTurn();
                try { c.handOff(); } finally { c.handOff(); }
            } catch (LocalClient.Stop | InterruptedException e) {
                // ended
            }
        });
        bot.setDaemon(true);
        bot.start();
        c.giveTurn();
        c.awaitTurn(2000);
        c.stopAsked = true;
        c.giveTurn();
        bot.join(2000);
        assertFalse(bot.isAlive(), "the stopped bot thread still waits for a turn");
    }
}
