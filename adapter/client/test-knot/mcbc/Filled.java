package mcbc;

import java.util.HashMap;
import java.util.Map;
import mcb.mc.GameItems;
import mcb.schem.Filling;
import mcb.schem.Nbt;
import mcb.schem.Nbt.CompoundTag;
import mcb.schem.Schem;
import mcb.schem.SchemContents;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** A small schematic with something in its containers and on its rails, for the tests: read by the real readers and the game's own data fixers. */
final class Filled {
    private final int sx, sy, sz, version;
    private final char[] ids;
    private final Nbt.ListTag palette = new Nbt.ListTag(), blocks = new Nbt.ListTag(), entities = new Nbt.ListTag();

    Filled(int sx, int sy, int sz) { this(sx, sy, sz, mcb.mc.GameStates.CURRENT); }
    Filled(int sx, int sy, int sz, int version) {
        this.sx = sx; this.sy = sy; this.sz = sz; this.version = version;
        ids = new char[sx * sy * sz];
        mcb.mc.BlockFacts.install();
        mcb.build.StateInfo.init();
    }

    static CompoundTag tag(Object... kv) {
        CompoundTag t = new CompoundTag();
        for (int i = 0; i < kv.length; i += 2) t.put((String) kv[i], kv[i + 1] instanceof String s ? new Nbt.StringTag(s) : kv[i + 1] instanceof Integer n ? Nbt.NumericTag.ofInt(n) : (Nbt.Tag) kv[i + 1]);
        return t;
    }
    static CompoundTag item(int slot, String id, int n) { return tag("Slot", Nbt.NumericTag.ofByte((byte) slot), "id", "minecraft:" + id, "count", n); }
    static CompoundTag named(CompoundTag item) { item.put("components", tag("minecraft:custom_name", "x")); return item; }

    Filled put(int x, int y, int z, BlockState s, CompoundTag... items) {
        ids[(y * sz + z) * sx + x] = (char) Block.getId(s);
        String n = s.toString().replace("Block{", "").replace("}", "");
        CompoundTag props = new CompoundTag();
        if (n.contains("[")) for (String kv : n.substring(n.indexOf('[') + 1, n.length() - 1).split(",")) props.put(kv.split("=")[0], new Nbt.StringTag(kv.split("=")[1]));
        palette.add(tag("Name", n.replaceAll("\\[.*", ""), "Properties", props));
        Nbt.ListTag l = new Nbt.ListTag();
        for (CompoundTag i : items) l.add(i);
        blocks.add(tag("pos", at(x, y, z), "state", palette.size() - 1, "nbt", tag("Items", l)));
        return this;
    }
    Filled cart(int x, int y, int z, String kind) {
        Nbt.ListTag p = new Nbt.ListTag();
        for (double d : new double[] {x + 0.5, y + 0.06, z + 0.5}) p.add(Nbt.NumericTag.ofDouble(d));
        entities.add(tag("pos", p, "nbt", tag("id", "minecraft:" + kind)));
        return this;
    }
    Schem schem() {
        Schem s = new Schem(sx, sy, sz, ids);
        try { s.filling = Filling.of(SchemContents.of(tag("size", at(sx, sy, sz), "palette", palette, "blocks", blocks, "entities", entities, "DataVersion", version)), new GameItems()); }
        catch (java.io.IOException e) { throw new IllegalStateException(e); }
        return s;
    }
    private static Nbt.ListTag at(int... c) { Nbt.ListTag l = new Nbt.ListTag(); for (int v : c) l.add(Nbt.NumericTag.ofInt(v)); return l; }
}
