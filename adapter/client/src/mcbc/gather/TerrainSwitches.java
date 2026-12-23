package mcbc.gather;

import mcb.bot.Builder;
import mcbc.GatherBridge;
import net.fabricmc.api.ClientModInitializer;

/**
 * The planner's switches for building in natural terrain, allowed for gathered builds: MCB_CLEARTRAP, MCB_STAIRSFIRST and
 * MCB_CROUCH (all off by default in the planner; -Dmcbc.stairsFirst=off and -Dmcbc.crouch=off keep the last two off here).
 * The only place that knows these fields of the Builder: a client entrypoint of its own, so gathering goes without it.
 */
public final class TerrainSwitches implements ClientModInitializer {
    @Override
    public void onInitializeClient() { GatherBridge.BUILDER.add(TerrainSwitches::set); }

    static void set(Builder b) {
        b.clearTrapHere = true;
        b.stairsFirstHere = !"off".equals(System.getProperty("mcbc.stairsFirst"));   // (MCB_STAIRSFIRST)
        b.crouchHere = !"off".equals(System.getProperty("mcbc.crouch"));   // (MCB_CROUCH)
    }
}
