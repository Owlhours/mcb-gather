package mcb.gather;

import mcb.game.GameClock;

/** A client and a wall clock without Minecraft. */
final class Sim {
    long wall = 1_000_000_000L;
    float rate = 20;
    boolean step, paused;
    final GameClock clock = new GameClock(() -> wall);

    /** n client ticks, each taking {@code wallMs}. */
    Sim ticks(int n, long wallMs) {
        for (int i = 0; i < n; i++) { wall += wallMs; clock.tick(step, paused); }
        return this;
    }

    /** So much game time at this rate. */
    Sim run(long gameMs) { return ticks((int) (gameMs / 50), Math.round(1000 / rate)); }

    /** 20: the normal client. Else the sped-up one, in step mode. */
    static Sim at(float rate) { Sim s = new Sim(); s.rate = rate; s.step = rate != 20; return s.ticks(1, 50); }
}
