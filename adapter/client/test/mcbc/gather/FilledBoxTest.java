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

/** A supply chest is entirely for the bot : a full shulker box or a named item counts and may be taken, after the plain ones. */
class FilledBoxTest {
    @Test void aFilledShulkerBoxIsTakenLast() {
        Client c = new Client();
        BlockPos at = new BlockPos(2, 64, 0);
        var box = c.chest(at);
        ItemStack full = new ItemStack(Items.SHULKER_BOX);
        full.set(net.minecraft.core.component.DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND, 40))));
        box.setItem(0, full);
        box.setItem(1, new ItemStack(Items.SHULKER_BOX));
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        st.boxes.add(new Storage.Box(at, null, "chest"));
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("shulker_box", 1), st);
        c.play(Client.action(r, "SurveyAction"), 100);
        assertEquals(2, st.boxes.get(0).count(Items.SHULKER_BOX));
        assertEquals("ok", c.play(Client.action(r, "HaulAction", Map.of(Items.SHULKER_BOX, 1), null), 100));
        assertTrue(ItemStack.matches(full, box.getItem(0)), "the filled one was taken");
        assertTrue(box.getItem(1).isEmpty());
        assertEquals("ok", c.play(Client.action(r, "HaulAction", Map.of(Items.SHULKER_BOX, 1), null), 100));
        assertTrue(box.getItem(0).isEmpty(), "the filled one is for the bot too");
    }
}
