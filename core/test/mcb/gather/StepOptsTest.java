package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class StepOptsTest {
    @Test void reads() {
        for (String s : new String[] {"lead:2,fps:50,lockstep:1", " lead:2, fps: 50 , lockstep:1 "}) {
            assertEquals(2, StepOpts.get(s, "lead", 8));
            assertEquals(50, StepOpts.get(s, "fps", 20));
            assertEquals(1, StepOpts.get(s, "lockstep", -1));
            assertEquals("", StepOpts.unknown(s));
        }
        assertEquals(8, StepOpts.get(null, "lead", 8));
        assertEquals(8, StepOpts.get("", "lead", 8));
    }

    @Test void whatIsNotUnderstoodIsLeftOutAndNamed() {
        assertEquals(20, StepOpts.get("fps:x,lead:2", "fps", 20));
        assertEquals(8, StepOpts.get("lead=2,stepLead:3", "lead", 8));
        assertEquals("fps:x, lead=2, stepLead:3", StepOpts.unknown("fps:x,lead=2,stepLead:3"));
    }

    @Test void stepModeIsLockOrStepFromThePropertyThenTheEnvironment() {
        for (String on : new String[] {"lock", "step"}) {
            assertTrue(StepOpts.stepMode(on, null));
            assertTrue(StepOpts.stepMode(on, "follow"));
            assertTrue(StepOpts.stepMode(null, on));
            assertTrue(StepOpts.stepMode("", on));
            assertFalse(StepOpts.stepMode("follow", on));
        }
        assertFalse(StepOpts.stepMode(null, null));
        assertFalse(StepOpts.stepMode("follow", null));
    }

    /** Half the tick rate, rounded up, for any rate; a number that is set wins. */
    @Test void framesFollowTheRate() {
        assertEquals(50, StepOpts.frames(0, 100));
        assertEquals(100, StepOpts.frames(0, 200));
        assertEquals(30, StepOpts.frames(0, 60));
        assertEquals(38, StepOpts.frames(0, 75));
        assertEquals(11, StepOpts.frames(0, 20.5f));
        assertEquals(250, StepOpts.frames(0, 10_000));   // (260 would be no limit)
        assertEquals(20, StepOpts.frames(20, 100));
        assertEquals(400, StepOpts.frames(400, 100));
        assertEquals(50, StepOpts.frames(StepOpts.get("lead:2", "fps", 0), 100));
    }

    /** What ClientRate starts with (it needs Minecraft: its source is read): lead 2 and half the rate, and nothing but
     *  stepOpts changes them - the harness still passes -Dmcbc.stepLead=8. */
    @Test void theDefaultsAndTheirOnlyOverride() throws Exception {
        String s = AnswerSitesTest.code("adapter/client/src/mcbc/ClientRate.java");
        for (String c : new String[] {"int LEAD = opt(\"lead\", 2);", "int FPS = opt(\"fps\", 0);", "int LOCKSTEP = STEP ? opt(\"lockstep\", -1) : -1;",
            "new StepClock(STEP, LOCKSTEP >= 0 ? LOCKSTEP : LEAD,",
            "return StepOpts.get(System.getProperty(\"mcbc.stepOpts\"), key, def);".replace("StepOpts", "mcb.gather.StepOpts"),
            "tickrate() >= 20 ? Math.max(limit, frames(s)) : limit;", "return mcb.gather.StepOpts.frames(FPS, s == null ? 20 : s.tickRateManager().tickrate());",
            "lead={} lockstep={} fps={} {} {}\", at, MODE, LOCKSTEP >= 0 ? LOCKSTEP : LEAD, LOCKSTEP >= 0 ? 1 : 0, frames(srv), mcbc.gather.OwnModes.line(), CLOCK"})
            assertTrue(s.contains(c), c);
        for (String old : new String[] {"mcbc.stepLead", "mcbc.stepFps", "mcbc.lockstep"}) assertFalse(s.contains("Integer(\"" + old), old);
    }
}
