package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

/** The own miner walks to that very cell; "at home" (range 0) is within 2.5 of it, which left the miner a step short everywhere. */
class OwnWalkExactTest {
    @Test void theMinersCellIsNotReachedFromTwoAway() {
        org.junit.jupiter.api.Assumptions.assumeTrue(OwnWalk.ON);
        Client c = new Client();
        OwnWalk.walkNear(new BlockPos(2, 64, 0), 0);
        OwnWalk.tick(c.mc);
        assertFalse(OwnWalk.walking(), "home: near enough");
        OwnWalk.walkTo(new BlockPos(2, 64, 0));
        OwnWalk.tick(c.mc);
        assertTrue(OwnWalk.walking(), "the miner's: two steps to go");
        c.me.at(new BlockPos(2, 64, 0));
        OwnWalk.tick(c.mc);
        assertFalse(OwnWalk.walking());
        OwnWalk.cancel();
    }
}
