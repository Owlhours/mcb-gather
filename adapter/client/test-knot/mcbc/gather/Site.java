package mcbc.gather;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcb.schem.Schem;
import mcbc.Driver;
import mcbc.TestPlayer;
import mcbc.TestServer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** A stone floor with chests on it in the test world, a player, and a gathering run over them. */
final class Site {
    static final int Y = 100;
    private static int next;

    final int x0;
    final Minecraft mc;
    final BlockPos home;

    /** A floor of its own, 96 x 48 (each site further out than the last). */
    Site() {
        x0 = 2000 * ++next;
        for (int x = -8; x < 88; x++) for (int z = -24; z < 24; z++) put(at(x, -1, z), Blocks.STONE);
        home = at(0, 0, 0);
        mc = TestPlayer.install(home);
        TestPlayer.onGoal = g -> { };
        Driver.supplies.clear();
        Storage.last = null;
    }

    BlockPos at(int x, int y, int z) { return new BlockPos(x0 + x, Y + y, z); }

    static void put(BlockPos p, Block b) { TestServer.level().setBlock(p, b.defaultBlockState(), 2 | 16); }

    /** A chest in the world holding these (item, count, item, count ...), one slot after the other. */
    static Container chest(BlockPos p, Object... what) {
        put(p, Blocks.CHEST);
        Container c = (Container) TestServer.level().getBlockEntity(p);
        int slot = 0;
        for (int i = 0; i < what.length; i += 2) {
            Item it = (Item) what[i];
            for (int n = (Integer) what[i + 1]; n > 0; n -= it.getDefaultMaxStackSize()) c.setItem(slot++, new ItemStack(it, Math.min(n, it.getDefaultMaxStackSize())));
        }
        return c;
    }

    /** What the run knows of a chest it opened. */
    static Storage.Box known(Storage st, BlockPos p, Object... what) {
        Storage.Box b = new Storage.Box(p, null, "chest");
        b.read = true;
        for (int i = 0; i < what.length; i += 2) b.items.merge((Item) what[i], (Integer) what[i + 1], Integer::sum);
        st.boxes.add(b);
        return b;
    }

    /** A run for a one-block build at 6 0 6 with this goal; nothing started. */
    GatherRun run(Storage st, Map<String, Integer> goal) {
        String[] why = new String[1];
        GameFacts facts = GameFacts.read(mc, why);
        if (facts == null) throw new IllegalStateException(why[0]);
        Schem s = new Schem(1, 1, 1, new char[] {(char) Block.getId(Blocks.GLASS.defaultBlockState())});
        try {
            Constructor<GatherRun> c = GatherRun.class.getDeclaredConstructor(String.class, Schem.class, BlockPos.class, BlockPos.class, Map.class, Map.class, GameFacts.class, Storage.class);
            c.setAccessible(true);
            GatherRun r = c.newInstance("test", s, at(6, 0, 6), home, new LinkedHashMap<>(goal), new LinkedHashMap<>(), facts, st);
            r.startMs = System.currentTimeMillis();
            return r;
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    // ---- GatherRun's private parts

    static Object get(Object o, String field) {
        try { Field f = o.getClass().getDeclaredField(field); f.setAccessible(true); return f.get(o); } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    static Object call(Object o, String method, Object... a) {
        for (Method m : o.getClass().getDeclaredMethods()) {
            if (!m.getName().equals(method) || m.getParameterCount() != a.length) continue;
            try { m.setAccessible(true); return m.invoke(o, a); }
            catch (InvocationTargetException e) { throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause()); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        }
        throw new IllegalArgumentException("no method " + method);
    }

    static int carried(Minecraft mc, Item i) { return GatherRun.count(mc.player, i); }

    static List<ItemStack> hotbar(Minecraft mc) { return mc.player.getInventory().getNonEquipmentItems().subList(0, 9); }

    /** What of n of the item the run still has to get, given what the supply containers hold for the build. */
    static java.util.Map<String, Integer> notInSupplies(Storage st, String item, int n) {
        Storage.Held h = st.held();
        return mcb.gather.StockPlan.split(java.util.Map.of(item, n), h.supplyHas(), h.all()).goal();
    }
}
