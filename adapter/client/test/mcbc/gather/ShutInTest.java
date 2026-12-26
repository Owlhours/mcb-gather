package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.Test;

/** Buried inside the base: only then, and only natural terrain, may be dug. */
class ShutInTest {
    static { new Client(); }   // (the game is set up there: before any test names a block)
    private static final BlockPos FEET = new BlockPos(0, 64, 0);

    /** Flat stone ground at 63 with air above it; round the feet walls of {@code wall}, 3 high; open overhead. */
    private static Client walled(Block wall) {
        Client c = new Client();
        for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) for (int y = 60; y <= 70; y++)
            c.level.blocks.put(new BlockPos(x, y, z), (y < 64 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        for (Direction d : Direction.Plane.HORIZONTAL) for (int y = 0; y < 3; y++) c.level.blocks.put(FEET.relative(d).above(y), wall.defaultBlockState());
        return c;
    }

    @Test void walledInByStoneTheFeetAndHeadBlocksBesideItMayBeDug() {
        Set<BlockPos> dig = ShutIn.blocksToDig(walled(Blocks.STONE).level, FEET);
        assertEquals(8, dig.size());
        assertTrue(dig.contains(FEET.south()) && dig.contains(FEET.south().above()));
        assertFalse(dig.contains(FEET.below()) || dig.contains(FEET.south().above(2)));
    }

    @Test void nothingIsDugWhereThereIsAWayToWalk() {
        Client c = walled(Blocks.STONE);
        for (int y = 0; y < 2; y++) c.level.blocks.put(FEET.north().above(y), Blocks.AIR.defaultBlockState());
        assertEquals(Set.of(), ShutIn.blocksToDig(c.level, FEET));
    }

    @Test void aStepUpIsAWayOut() {
        Client c = walled(Blocks.STONE);
        for (int y = 1; y < 3; y++) c.level.blocks.put(FEET.east().above(y), Blocks.AIR.defaultBlockState());
        assertEquals(Set.of(), ShutIn.blocksToDig(c.level, FEET));
    }

    @Test void whatAPlayerBuildsWithIsNeverDug() {
        assertEquals(Set.of(), ShutIn.blocksToDig(walled(Blocks.OAK_PLANKS).level, FEET));
        assertEquals(Set.of(), ShutIn.blocksToDig(walled(Blocks.COBBLESTONE).level, FEET));
        assertEquals(Set.of(), ShutIn.blocksToDig(walled(Blocks.STONE_BRICKS).level, FEET));
    }

    @Test void besideADoorNothingIsDug() {
        Client c = walled(Blocks.STONE);
        c.level.blocks.put(FEET.west(), Blocks.OAK_DOOR.defaultBlockState());
        c.level.blocks.put(FEET.west().above(), Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        assertEquals(Set.of(), ShutIn.blocksToDig(c.level, FEET));
    }

    @Test void theGuardLetsThoseBlocksBeBrokenAndNoOthers() {
        BaseGuard g = new BaseGuard(-8, -8, 8, 8, false, null, null);
        BaseGuard.set(g);
        try {
            assertFalse(BaseGuard.allowsBreak(FEET.south()));
            g.dugOut = Set.of(FEET.south());
            assertTrue(BaseGuard.allowsBreak(FEET.south()));
            assertFalse(BaseGuard.wouldRefuse(FEET.south()));
            assertFalse(BaseGuard.allowsBreak(FEET.north()));
            BaseGuard look = new BaseGuard(0, 0, -1, -1, true, null, null);   // (looking into containers: nothing, anywhere)
            look.dugOut = Set.of(FEET.south());
            BaseGuard.set(look);
            assertFalse(BaseGuard.allowsBreak(FEET.south()));
        } finally { BaseGuard.clear(); }
    }
}
