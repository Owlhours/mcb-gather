package mcbc.gather;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

/** The player takes over: a movement, jump, sneak, click or inventory key, or a screen they open. For a gathering run and a farm harvest. */
final class OwnerKeys {
    private final Set<KeyMapping> heldAtStart = new HashSet<>();

    static final String SCREEN = "a screen was opened";

    private static KeyMapping[] controls(Minecraft mc) {
        var o = mc.options;
        // (as Safety counts them for a build)
        java.util.List<KeyMapping> keys = new java.util.ArrayList<>(java.util.Arrays.asList(o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keyShift, o.keyAttack, o.keyUse, o.keyInventory, o.keyDrop, o.keySwapOffhand));
        if (o.keyHotbarSlots != null) keys.addAll(java.util.Arrays.asList(o.keyHotbarSlots));
        keys.removeIf(java.util.Objects::isNull);   // (a test's bare Options)
        return keys.toArray(new KeyMapping[0]);
    }

    /** At the start and on resume: a key that is down already counts only once it has been let go. */
    void remember(Minecraft mc) {
        heldAtStart.clear();
        for (KeyMapping k : controls(mc)) if (mcbc.Keys.isPressed(k)) heldAtStart.add(k);
    }

    /** What the player did, or null. */
    String pressed(Minecraft mc) {
        var screen = mc.gui.screen();
        if (screen != null && !(screen instanceof AbstractContainerScreen) && !(screen instanceof ChatScreen)
            && !screen.getClass().getName().startsWith("mcbc.")) return SCREEN + " (" + screen.getClass().getSimpleName() + ")";
        // in Tactical View's watch mode the keys move the camera; with a screen open they type
        boolean elsewhere = mcbc.TacticalWatch.pose() != null || screen != null;
        for (KeyMapping k : controls(mc)) {
            boolean down = mcbc.Keys.isPressed(k);
            if (!down) heldAtStart.remove(k);
            else if (elsewhere) heldAtStart.add(k);
            else if (!heldAtStart.contains(k)) return "you pressed " + k.getName().replace("key.", "");
        }
        return null;
    }
}
