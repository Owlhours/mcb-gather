package mcbc;

import java.util.List;
import mcb.schem.Schem;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/** The builder's own word on a placement with these supply containers. */
public final class Layouts {
    private Layouts() { }

    /** Why the builder would not start, or null. */
    public static String problem(Minecraft mc, Schem s, BlockPos origin, BlockPos... supplies) {
        return new Job(mc, "test", s, origin.getX(), origin.getY(), origin.getZ(), List.of(supplies)).layoutProblem;
    }
}
