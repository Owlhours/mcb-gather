package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertFalse;

import mcb.gather.Step;
import org.junit.jupiter.api.Test;

class ShearActionTest {
    @Test void aHuntPutsNoBlocksDownSoItLeavesNoScaffolding() {
        assertFalse(new ShearAction(null, new Step.Hunt("white_wool", 3, "sheep", "shears")).placeOk());
    }
}
