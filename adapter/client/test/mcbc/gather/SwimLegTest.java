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

/** With swimming on (MCB_SWIM), the client does not stop "in water" while the builder swims a way it planned; it still does when the bot is
 *  in water and stays there without one. */
class SwimLegTest {
    final Client c = new Client();
    mcbc.Job job;

    String check(boolean swimOn, String activity, int ticks) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(mcb.bot.Grid.SWIM == swimOn, "MCB_SWIM is the other way in this run (tools/test-client.sh runs this class both ways)");
        job = Client.make(mcbc.Job.class);
        Client.set(mcbc.Job.class, "setup", job, mcbc.BuildSetup.PLAYER);
        var b = Client.make(mcb.bot.Builder.class);
        Client.set(Class.forName("mcb.bot.BuildState"), "activity", b, activity);
        Client.set(mcbc.Job.class, "builder", job, b);
        Client.set(mcbc.Job.class, "setbackTimes", job, new mcb.game.GameTimers.Setbacks(mcbc.GameTime.CLOCK));
        c.me.wet = true;
        Client.set(net.minecraft.world.entity.player.Player.class, "foodData", c.me, new net.minecraft.world.food.FoodData());
        String r = null;
        for (int i = 0; i < ticks && r == null; i++) r = mcbc.Safety.check(c.mc, job);
        return r;
    }

    @Test void aPlannedSwimIsNotStopped() throws Exception { assertNotEquals("in water", check(true, "swim", 400)); }

    @Test void norWhileTheWayOutIsLookedFor() throws Exception { assertNotEquals("in water", check(true, "place", 40)); }

    @Test void stuckInWaterStillStops() throws Exception { assertEquals("in water", check(true, "place", 400)); }

    @Test void withoutSwimmingItStopsAtOnce() throws Exception { assertEquals("in water", check(false, "place", 1)); }

    /** With jump held the body bobs clear of the water every few ticks: that is still in water. */
    @Test void bobbingIsStillInWater() throws Exception {
        check(true, "place", 1);
        c.me.air = true;   // (not on the ground)
        String r = null;
        for (int i = 0; i < 400 && r == null; i++) { c.me.wet = i % 10 != 0; r = mcbc.Safety.check(c.mc, job); }
        assertEquals("in water", r);
    }
}
