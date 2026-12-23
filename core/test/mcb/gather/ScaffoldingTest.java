package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The list of scaffolding kinds Baritone is given, over rounds, ticks and the walk home's climbs. */
class ScaffoldingTest {
    final Scaffolding s = new Scaffolding();
    /** What the bot carries; the tests change it between ticks. */
    final Map<String, Integer> have = new HashMap<>();
    /** Baritone's list, as GatherRun would leave it. */
    List<String> baritone;

    /** One tick, as GatherRun.scaffoldTick does it. */
    void tick() {
        List<String> kinds = s.due(() -> have);
        if (kinds == null) return;
        baritone = kinds;
        s.given(kinds);
    }

    /** Longer than the 10 ticks between two looks. */
    void ticks() {
        for (int i = 0; i < 20; i++) tick();
    }

    /** A new round, as GatherRun.scaffoldRule does it. */
    void round(Map<String, Integer> goal, Set<String> used) {
        s.round(have, goal, used);
        tick();
    }

    // ---- a kind leaves the list at its goal count

    @Test
    void goalKindLeavesTheListAtItsGoalCount() {
        have.put("dirt", 41);
        round(Map.of("dirt", 32), Set.of());
        assertEquals(List.of("dirt"), baritone);
        have.put("dirt", 33);
        ticks();
        assertEquals(List.of("dirt"), baritone, "one spare left");
        have.put("dirt", 32);
        ticks();
        assertEquals(List.of(), baritone, "placed down to 1 of the goal's 32");
        have.put("dirt", 33);
        ticks();
        assertEquals(List.of("dirt"), baritone, "back over the goal in the same round");
    }

    @Test
    void kindOutsideTheGoalStaysUntilItIsGone() {
        have.put("netherrack", 3);
        have.put("dirt", 41);
        round(Map.of("dirt", 32), Set.of());
        assertEquals(List.of("dirt", "netherrack"), baritone);
        have.put("netherrack", 1);
        have.put("dirt", 32);
        ticks();
        assertEquals(List.of("netherrack"), baritone);
        have.remove("netherrack");
        ticks();
        assertEquals(List.of(), baritone);
    }

    @Test
    void theFloorIsLookedAtEvery10Ticks() {
        have.put("dirt", 41);
        round(Map.of("dirt", 32), Set.of());
        have.put("dirt", 32);
        int n = 0;
        while (!baritone.isEmpty() && n < 100) { tick(); n++; }
        assertTrue(n >= 1 && n <= 10, "off the list after " + n + " ticks");
    }

    @Test
    void aRoundAllowsSpareKindsOnly() {
        have.put("dirt", 40);          // goal 32: 8 spare is not "well beyond"
        have.put("cobblestone", 64);   // a planned step uses it
        have.put("netherrack", 5);
        have.put("stone", 9);          // a step's ingredient, named with its namespace
        round(Map.of("dirt", 32), Set.of("cobblestone", "minecraft:stone"));
        assertEquals(List.of("netherrack"), baritone);
    }

    @Test
    void theFirstRoundSetsTheListEvenWhenNothingIsAllowed() {
        round(Map.of(), Set.of());
        assertEquals(List.of(), baritone, "Baritone's own default list must not stay");
        assertNull(s.due(() -> have));
    }

    // ---- the walk home's list is not overwritten mid-round

    /** A round in the build's-dirt-is-needed state: dirt 30 of 32 is off the list, netherrack is on it. */
    private void walkingHomeShortOfDirt() {
        have.put("dirt", 30);
        have.put("netherrack", 5);
        round(Map.of("dirt", 32), Set.of());
        assertEquals(List.of("netherrack"), baritone);
    }

    /** The climb puts the netherrack down: the round's floors would now take everything off the list. */
    private void climbOn() {
        have.remove("netherrack");
        for (int i = 0; i < 100; i++) assertNull(s.due(() -> have), "tick " + i + ": the round's list is put back over the climb's");
    }

    @Test
    void stuckBelowTheStartClimbKeepsItsList() {
        walkingHomeShortOfDirt();
        baritone = s.climb(Arrays.asList(Scaffolding.KINDS), have);
        assertEquals(List.of("dirt", "netherrack"), baritone, "the build's own dirt too");
        climbOn();
    }

    @Test
    void wellBelowHomeClimbKeepsItsList() {
        walkingHomeShortOfDirt();
        baritone = s.climb(WalkHome.climbKinds(List.of("dirt"), Scaffolding.KINDS), have);
        assertEquals(List.of("dirt", "netherrack"), baritone);
        climbOn();
    }

    @Test
    void pillarKeepsItsList() {
        walkingHomeShortOfDirt();
        baritone = s.pillar(List.of("dirt", "cobblestone", "netherrack"), have);
        assertEquals(List.of("dirt", "netherrack"), baritone, "carried kinds only");
        climbOn();
    }

    @Test
    void pillarWithNothingToPutDownStillHoldsTheList() {
        walkingHomeShortOfDirt();
        assertEquals(List.of(), s.pillar(List.of("cobblestone"), have));
        climbOn();
    }

    @Test
    void climbWithNothingToPutDownLeavesTheRoundsList() {
        walkingHomeShortOfDirt();
        assertEquals(List.of(), s.climb(List.of("cobblestone"), have));
        have.remove("netherrack");
        ticks();
        assertEquals(List.of(), baritone, "the round's floors still apply");
    }

    @Test
    void theNextRoundSetsItsOwnListAgain() {
        walkingHomeShortOfDirt();
        baritone = s.climb(Arrays.asList(Scaffolding.KINDS), have);
        s.round(have, Map.of("dirt", 32), Set.of());
        List<String> again = s.due(() -> have);
        assertNotNull(again, "the same list as before the climb, but Baritone holds the climb's");
        assertEquals(List.of("netherrack"), again);
    }
}
