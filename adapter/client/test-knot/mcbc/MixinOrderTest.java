package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** The order in which this mod's mixins of several sides (the builder's, Tactical View's if it is there, gathering's) come at one place. */
class MixinOrderTest {
    /** The handlers called in a method of a class as the game loads it, by the names they have in their mixins, in order; other mods' as "other". */
    static List<String> handlers(String type, String method) throws Exception {
        ClassNode c = new ClassNode();
        Class.forName(type, false, MixinOrderTest.class.getClassLoader());
        // (tools/test-client-knot.sh has Mixin write down what it makes: -Dmixin.debug.export=true)
        new ClassReader(Files.readAllBytes(Path.of(".mixin.out/class/" + type.replace('.', '/') + ".class"))).accept(c, 0);
        List<String> out = new ArrayList<>();
        for (MethodNode m : c.methods) if (m.name.equals(method)) for (AbstractInsnNode i : m.instructions)
            if (i instanceof MethodInsnNode call && call.owner.equals(c.name) && call.name.matches("(handler|modify|redirect|wrap)[A-Za-z]*\\$.*")) {
                int at = call.name.indexOf("mcbc$");
                String n = at < 0 ? "other" : call.name.substring(at + 5);
                if (at >= 0 || !out.contains("other") || !out.getLast().equals("other")) out.add(n);
            }
        System.out.println("handlers in " + type + "." + method + ": " + out);
        return out;
    }

    private static List<String> order(String type, String method, String... wanted) throws Exception {
        List<String> all = handlers(type, method);
        List<String> want = new ArrayList<>(List.of(wanted));
        try { Class.forName("mcbc.tactical.TacticalHooks", false, MixinOrderTest.class.getClassLoader()); } catch (ClassNotFoundException e) { want.removeIf(w -> w.startsWith("fence") || w.equals("beforeUse") || w.equals("afterUse")); }
        assertEquals(want, all.stream().filter(want::contains).toList(), all.toString());
        return all;
    }

    private static final String MC = "net.minecraft.client.Minecraft", HANDS = "net.minecraft.client.multiplayer.MultiPlayerGameMode";

    /** A tick the step clock skips is none for the bot; the containers are looked at when all else of the tick is done. */
    @Test void theTick() throws Exception {
        List<String> all = order(MC, "tick", "skipTick", "tick", "supplyTick");
        assertEquals("skipTick", all.getFirst());
        assertEquals("supplyTick", all.getLast());
    }

    @Test void theKeys() throws Exception { order(MC, "handleKeybinds", "aim", "keys", "dig", "attack"); }

    /** The fence, then the base guard, then the break taken up again. */
    @Test void aBreakRefusedIsNotTakenUp() throws Exception {
        order(HANDS, "startDestroyBlock", "fenceStart", "guardStart", "resume");
        order(HANDS, "continueDestroyBlock", "fenceContinue", "guardContinue");
        order(HANDS, "destroyBlock", "fenceDestroy", "guardDestroy");
    }

    /** A use the base guard refuses is not taken for a container about to open. */
    @Test void aUseRefusedIsNotNoted() throws Exception {
        List<String> all = order(HANDS, "useItemOn", "beforeUse", "guardUse", "supplyClick");
        assertEquals("supplyClick", all.stream().filter(n -> !n.equals("afterUse") && !n.equals("other")).toList().getLast());
    }
}
