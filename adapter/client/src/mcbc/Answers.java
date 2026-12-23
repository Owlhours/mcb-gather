package mcbc;

import mcb.gather.AnswerWait;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.AbstractContainerMenu;

/** The server's answers as this client sees them, for {@link AnswerWait}. Without mcbc.clientRate: no change at all. */
public final class Answers {
    private Answers() { }

    /** How many client ticks later than at 1x an answer can be seen; 0 without mcbc.clientRate. */
    public static final int LATE = ClientRate.FOLLOW ? AnswerWait.late(ClientRate.LEAD) : 0;

    /** The server has answered every block click made so far (its block-changed acknowledgement). */
    public static boolean settled(Minecraft mc) {
        return LocalClient.pendingPredictions == null || LocalClient.pendingPredictions.applyAsInt(mc.level) == 0;
    }

    /** The open menu's contents have arrived. */
    public static boolean filled(AbstractContainerMenu m) { return AnswerWait.filled(m.containerId == LocalClient.contentsArrived, LATE); }
}
