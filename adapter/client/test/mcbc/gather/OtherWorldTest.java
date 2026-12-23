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

/** A survey made in one world is not used in another. */
class OtherWorldTest {
    @Test void aSurveyOfAnotherWorldIsNotUsed() {
        Client a = new Client();
        Storage.last = null;
        String no = GatherRunSurvey.start(a);
        assertNull(no);
        Storage st = Storage.last;
        assertNotNull(st);
        assertSame(st, Storage.recent(new BlockPos(0, 64, 0), 32));
        a.mc.level = Client.make(Client.Level.class);   // another world, the same coordinates
        assertNull(Storage.recent(new BlockPos(0, 64, 0), 32));
    }
}
