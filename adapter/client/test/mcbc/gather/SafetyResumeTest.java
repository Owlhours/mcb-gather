package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A gathered build paused for water, a fall or damage goes on by itself once the player stands; every other pause stays, and so
 * does one of these once the player pauses, stops or takes the controls. Six times at most.
 */
class SafetyResumeTest {
    static final String DAMAGE = "took damage (health 20.0 -> 19.0)", WATER = "in water",
        FALL = "falling (5.3 blocks: it would hurt; feet at 70.0, fell 0.0, vy -0.100)";
    final Client c = new Client();
    final BlockPos home = new BlockPos(0, 64, 0), away = new BlockPos(12, 64, 0), aWall = new BlockPos(4, 64, 0);
    GatherRun r;
    PausedBuild job;

    @AfterEach void end() {
        PausedBuild.clear();
        GatherRun.current = null;
        GatherBaritone.walk = null;
        BaseGuard.standing(null);
        BaseGuard.clear();
    }

    /** The run has handed over to the builder, which is now paused; the player is at {@code at}. */
    private void building(String reason, BlockPos at) {
        GatherBaritone.calls.clear();
        c.me.at(at);
        r = c.run(home, Map.of("glass", 8), null, Client.facts());
        r.state = GatherRun.State.BUILDING;
        job = new PausedBuild(c, reason);
    }

    private void ticks(int n) {
        for (int i = 0; i < n && GatherRun.current == r && !job.resumeAsked(); i++) GatherRun.tick(c.mc);
    }

    @Test void itGoesOnAfterDamageOnceStandingTwoSeconds() {
        building(DAMAGE, home);
        ticks(GatherRun.PAUSE_TICKS - 1);
        assertFalse(job.resumeAsked());
        ticks(2);
        assertTrue(job.resumeAsked(), r.log.toString());
        assertEquals(1, r.autoResumes);
        assertFalse(GatherBaritone.calls.contains("walkNear"));
    }

    @Test void afterWaterOrAFallItWalksHomeBreakingNothing() {
        for (String why : new String[] {WATER, FALL}) {
            building(why, away);
            ticks(100);
            assertFalse(job.resumeAsked(), why);
            assertTrue(GatherBaritone.calls.contains("walkNear"), why);
            assertFalse(BaseGuard.allowsBreak(aWall), why);   // (the build stands here: the walk breaks nothing)
            c.me.at(home);
            ticks(100);
            assertTrue(job.resumeAsked(), why + " " + r.log);
            assertTrue(BaseGuard.allowsBreak(aWall), why);
            assertTrue(GatherBaritone.calls.contains("restore"), why);
            end();
        }
    }

    @Test void notWhileInTheWaterOrInTheAir() {
        building(WATER, home);
        c.me.wet = true;
        ticks(2000);
        assertFalse(job.resumeAsked());
        end();
        building(FALL, home);
        c.me.air = true;
        ticks(2000);
        assertFalse(job.resumeAsked());
    }

    /** A home it cannot get back to: the walk ends and does not start again. */
    @Test void theWalkBackGivesUp() {
        building(WATER, away);
        c.me.wet = true;
        ticks(GatherRun.WALK_BACK_TICKS + 5);
        assertFalse(r.walkingBack());
        assertTrue(BaseGuard.allowsBreak(aWall));
        long walks = GatherBaritone.calls.stream().filter("walkNear"::equals).count();
        ticks(500);
        assertFalse(job.resumeAsked());
        assertEquals(walks, GatherBaritone.calls.stream().filter("walkNear"::equals).count());
    }

    @Test void everyOtherPauseStays() {
        for (String why : new String[] {"/mcbc pause", "pause key", "you pressed a movement key", "you pressed jump/sneak", "you clicked", "you turned the view",
                "screen open (PauseScreen)", "chat open", "died", "health low (4.0)", "in lava or on fire", "hostile Zombie 3 blocks away", "hungry (food 2): eat, then /mcbc resume"}) {
            building(why, home);
            ticks(200);
            assertFalse(job.resumeAsked(), why);
            assertEquals(why, job.reason());
            end();
        }
    }

    @Test void theOwnersPauseOnTopOfItStays() {
        building(FALL, away);
        ticks(10);
        job.call("pause", "/mcbc pause");
        c.me.at(home);
        ticks(300);
        assertFalse(job.resumeAsked());
        assertFalse(r.walkingBack());
        assertTrue(BaseGuard.allowsBreak(aWall));
    }

    /** K pressed at a bot that walks under a paused build stops it; it does not resume the build. */
    @Test void thePauseKeyHoldsAWalkingBot() throws Exception {
        building(WATER, away);
        ticks(5);
        var key = new net.minecraft.client.KeyMapping("test.pause", -1, net.minecraft.client.KeyMapping.Category.MISC);
        Client.set(net.minecraft.client.KeyMapping.class, "clickCount", key, 1);
        Client.set(mcbc.McbcMod.class, "pauseKey", null, key);
        var poll = mcbc.McbcMod.class.getDeclaredMethod("pollKey");
        poll.setAccessible(true);
        var hang = Class.forName("mcbc.GatherMod").getDeclaredMethod("hooks");
        hang.setAccessible(true);
        hang.invoke(null);
        try { poll.invoke(null); } finally {
            Client.set(mcbc.McbcMod.class, "pauseKey", null, null);
            for (var l : java.util.List.of(mcbc.Hooks.TICK, mcbc.Hooks.EVENTS, mcbc.Hooks.MOUSE, mcbc.Hooks.HOLDERS)) l.clear();
        }
        assertEquals("pause key", job.reason());
        c.me.at(home);
        ticks(300);
        assertFalse(job.resumeAsked());
        assertFalse(r.walkingBack());
    }

    @Test void theOwnerAtTheControlsHoldsIt() {
        building(DAMAGE, home);
        ticks(10);
        Client.set(net.minecraft.client.gui.Gui.class, "screen", c.mc.gui, Client.make(net.minecraft.client.gui.screens.PauseScreen.class));
        ticks(5);
        Client.set(net.minecraft.client.gui.Gui.class, "screen", c.mc.gui, null);
        ticks(300);
        assertFalse(job.resumeAsked());
        assertTrue(job.reason().startsWith("a screen was opened"), job.reason());
    }

    @Test void theOwnerTurningTheViewHoldsIt() {
        building(DAMAGE, home);
        ticks(10);
        Client.set(net.minecraft.world.entity.Entity.class, "yRot", c.me, 30f);
        ticks(300);
        assertFalse(job.resumeAsked());
        assertEquals("you turned the view", job.reason());
    }

    @Test void theMouseDuringTheWalkBackHoldsIt() {
        for (String why : new String[] {WATER, FALL}) {
            building(why, away);
            ticks(5);
            assertTrue(r.walkingBack(), why);
            GatherRun.ownerMouse();   // (the walker is steering: the angles alone cannot tell)
            ticks(1);
            assertFalse(r.walkingBack(), why);
            c.me.at(home);
            ticks(300);
            assertFalse(job.resumeAsked(), why);
            assertEquals("you turned the view", job.reason(), why);
            end();
        }
    }

    /** The mouse moved between the pause and the run's first look at it. */
    @Test void theMouseRightAfterThePauseHoldsIt() {
        building(FALL, home);
        GatherRun.ownerMouse();
        ticks(300);
        assertFalse(job.resumeAsked());
    }

    /** Every key Safety counts for a build is one the player holds it with: drop, swap hands and the hotbar too. */
    @Test void dropSwapAndHotbarKeysAreTheOwnersToo() throws Exception {
        building(DAMAGE, home);
        var slot = new net.minecraft.client.KeyMapping("test.slot1", -1, net.minecraft.client.KeyMapping.Category.MISC);
        Client.set(net.minecraft.client.Options.class, "keyHotbarSlots", c.mc.options, new net.minecraft.client.KeyMapping[] {slot});
        var m = OwnerKeys.class.getDeclaredMethod("controls", net.minecraft.client.Minecraft.class);
        m.setAccessible(true);
        var keys = java.util.List.of((net.minecraft.client.KeyMapping[]) m.invoke(null, c.mc));
        assertTrue(keys.contains(c.mc.options.keyDrop));
        assertTrue(keys.contains(c.mc.options.keySwapOffhand));
        assertTrue(keys.contains(slot));
    }

    @Test void aStopDuringTheWalkBackEndsTheWalk() {
        building(WATER, away);
        ticks(5);
        assertTrue(r.walkingBack());
        r.stop(c.mc, "/mcbc stop");
        assertFalse(r.walkingBack());
        assertNull(GatherRun.current);
        assertTrue(GatherBaritone.calls.contains("restore"));
        assertTrue(BaseGuard.allowsBreak(aWall));
        assertFalse(job.resumeAsked());
    }

    @Test void aDeadPlayerIsNotResumed() {
        building(DAMAGE, home);
        c.me.dead = true;
        ticks(300);
        assertFalse(job.resumeAsked());
    }

    @Test void sixTimesAtMost() {
        building(DAMAGE, home);
        for (int i = 0; i < GatherRun.MAX_AUTO_RESUMES + 3; i++) {
            job.pause(DAMAGE);
            ticks(100);
            assertEquals(i < GatherRun.MAX_AUTO_RESUMES, job.resumeAsked(), "pause " + (i + 1));
            job.state("RUNNING");
            GatherRun.tick(c.mc);
        }
    }
}
