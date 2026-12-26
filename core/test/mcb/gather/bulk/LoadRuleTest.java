package mcb.gather.bulk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import org.junit.jupiter.api.Test;

class LoadRuleTest {
    static final ToIntFunction<String> STACK = i -> i.endsWith("_door") || i.endsWith("_sign") ? 16 : 64;

    private static Map<String, Integer> map(Object... kv) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], (Integer) kv[i + 1]);
        return out;
    }

    @Test void bulkIsMoreThanOneLoad() {
        assertEquals(4, LoadRule.slots(map("cobblestone", 129, "oak_door", 2), STACK));
        assertEquals(2, LoadRule.slots(map("oak_door", 17), STACK));
        assertFalse(LoadRule.bulk(24, 0));
        assertTrue(LoadRule.bulk(25, 0));
        assertFalse(LoadRule.bulk(30, 40));
    }

    @Test void aBatchIsAtMostItsSlotsInTheGoalsOrder() {
        Map<String, Integer> b = LoadRule.batch(map("stone", 1000, "glass", 500, "oak_door", 20), map(), STACK, 4);
        assertEquals(map("stone", 256), b);
        b = LoadRule.batch(map("stone", 100, "oak_door", 40, "glass", 500), map(), STACK, 4);
        assertEquals(List.of("stone", "oak_door"), List.copyOf(b.keySet()));
        assertEquals(32, b.get("oak_door"));
    }

    @Test void whatIsCarriedOrStoredTakesNoRoomOfTheBatch() {
        Map<String, Integer> b = LoadRule.batch(map("dirt", 32, "stone", 1000, "glass", 500), map("dirt", 32, "glass", 600), STACK, 2);
        assertEquals(map("dirt", 32, "stone", 128, "glass", 500), b);
    }

    @Test void whatIsLeftOfAGoal() {
        assertEquals(map("glass", 1), LoadRule.less(map("stone", 10, "glass", 3), map("stone", 12, "glass", 2)));
    }

    @Test void theTemporaryBlocksMayBeSpentOnTheWayToTheSite() {
        assertEquals(map("cobblestone", 352, "stone", 5), LoadRule.spendable(map("dirt", 32, "cobblestone", 384, "stone", 5), 32));
    }

    @Test void aDepositKeepsWhatThePlanUsesAndTheRunNeeds() {
        Map<String, Integer> give = LoadRule.spare(map("cobblestone", 200, "stone", 100, "chest", 3, "furnace", 1, "coal", 10, "oak_log", 5), map("stone", 30, "oak_log", 8));
        assertEquals(map("cobblestone", 168, "stone", 70, "chest", 1), give);
        assertTrue(LoadRule.worthDeposit(give, STACK));
        assertFalse(LoadRule.worthDeposit(map("stone", 3, "dirt", 20), STACK));
        assertTrue(LoadRule.worthDeposit(map("oak_door", 16), STACK));
    }
}
