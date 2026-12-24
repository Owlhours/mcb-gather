package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** The own walker plans no pillar or bridge into the box of a half-built build (with no base guard up either). */
class OwnWalkKeptBoxTest {
    @AfterEach void end() { OwnWalk.cancel(); BaseGuard.standing(null); BaseGuard.clear(); }

    @Test void theWalkersPlacingRuleKeepsOutOfTheBox() {
        Assumptions.assumeTrue(OwnWalk.ON, "the own walker is off in this run (tools/test-client.sh runs this class with it on)");
        Client c = new Client();
        BlockPos kept = new BlockPos(2, 64, 0);
        BaseGuard.standing(kept::equals);
        OwnWalk.walkNear(new BlockPos(6, 64, 0), 0);
        OwnWalk.tick(c.mc);
        var plan = (mcb.bot.WalkPlan) Client.get(OwnWalk.class, "plan", null);
        assertNotNull(plan);
        assertFalse(plan.pillarRule.ok(kept.getX(), kept.getY(), kept.getZ()));
        assertTrue(plan.pillarRule.ok(3, 64, 0));
    }
}
