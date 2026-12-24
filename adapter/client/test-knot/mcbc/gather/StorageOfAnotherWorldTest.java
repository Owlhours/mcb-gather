package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import mcbc.TestClient;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The last survey is used again for 5 minutes, but only in the world it was made in. */
class StorageOfAnotherWorldTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    @Test
    void aSurveyIsNotUsedInAnotherWorld() {
        Minecraft mc = TestWorld.fresh(AT);
        Storage.last = Storage.find(mc, AT, 16);
        assertSame(Storage.last, Storage.recent(AT, 16));
        TestClient.set(mc, "level", TestWorld.level());   // (left, and joined another world, or went through a portal)
        assertNull(Storage.recent(AT, 16));
    }
}
