package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import baritone.api.utils.BlockOptionalMeta;
import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * What Baritone counts as a drop of the block it mines (it walks to those lying about). It rolls the block's loot table
 * on a stub level without a server; Fabric's loot API asks that level for getServer().reloadableRegistries(), and the
 * NullPointerException left every block without drops, so no dropped item was ever fetched.
 * (Baritone keeps the answer per block for the life of the game: each test asks about blocks of its own.)
 */
class BlockDropsTest {
    @BeforeAll
    static void server() { TestServer.get(); }

    private static boolean drops(Block b, Item i) { return new BlockOptionalMeta(b).matches(new ItemStack(i)); }

    @Test
    void aLogOnTheGroundIsADropOfALog() {
        TestClient.install(true);
        assertTrue(drops(Blocks.OAK_LOG, Items.OAK_LOG));
    }

    @Test
    void stoneDropsCobblestoneAndNotStone() {
        TestClient.install(true);
        assertTrue(drops(Blocks.STONE, Items.COBBLESTONE));
        assertFalse(drops(Blocks.STONE, Items.STONE));
    }

    @Test
    void onAServerOfSomebodyElseABlockDropsItself() {
        TestClient.install(false);
        assertTrue(drops(Blocks.BIRCH_LOG, Items.BIRCH_LOG));
    }

    /** The roll's netherite pickaxe gets no leaves block; the sheared one lying is walked to all the same. */
    @Test
    void leavesAreADropOfLeaves() {
        TestClient.install(true);
        // (off: the loot roll alone; asked directly, as Baritone keeps its first answer)
        System.setProperty("mcbc.shears", "off");
        try { assertFalse(BlockDrops.of(Blocks.BIRCH_LEAVES, TestServer.get()).stream().anyMatch(s -> s.is(Items.BIRCH_LEAVES))); } finally { System.clearProperty("mcbc.shears"); }
        assertTrue(drops(Blocks.SPRUCE_LEAVES, Items.SPRUCE_LEAVES));   // (on, the default)
    }

    /** What was answered on somebody else's server (which tells no loot tables) is not kept for one's own world. */
    @Test
    void afterAServerOfSomebodyElseOnesOwnWorldIsAskedAgain() {
        TestClient.install(false);
        // (Meteor's Baritone with our mixin: the block itself; a newer one knows the game's own loot tables)
        assertTrue(drops(Blocks.DEEPSLATE, Items.DEEPSLATE) || drops(Blocks.DEEPSLATE, Items.COBBLED_DEEPSLATE));
        TestClient.install(true);
        assertTrue(drops(Blocks.DEEPSLATE, Items.COBBLED_DEEPSLATE));
    }

    /** On somebody else's server the right answer from one's own world stays. */
    @Test
    void whatOnesOwnWorldSaidStaysOnAServer() {
        TestClient.install(true);
        assertTrue(drops(Blocks.COAL_ORE, Items.COAL));
        TestClient.install(false);
        assertTrue(drops(Blocks.COAL_ORE, Items.COAL));
    }
}
