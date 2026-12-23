package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** While the run is paused the player has the game back, in their base too; the guard is up again when it goes on. */
class PausedGuardTest {
    @Test void aPauseGivesTheBaseBack() {
        Client c = new Client();
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = true;
        st.boxes.add(b);
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("stone", 1), st, Client.facts());
        r.start(c.mc);
        BlockPos wall = new BlockPos(4, 64, 0);
        assertFalse(BaseGuard.allowsBreak(wall));
        r.pause(c.mc, "you pressed forward");
        assertTrue(BaseGuard.allowsBreak(wall));
        r.resume(c.mc);
        assertFalse(BaseGuard.allowsBreak(wall));
    }
}
