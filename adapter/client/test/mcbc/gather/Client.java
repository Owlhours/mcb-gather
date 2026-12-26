package mcbc.gather;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcb.schem.Schem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A client without a window for the storage tests: the game's own inventory, menus, clicks and blocks, over a small world held in a
 * map. A click on a chest opens its real menu at once; the player stands still (nothing walks).
 */
@SuppressWarnings({"removal", "deprecation"})
public final class Client {
    static final sun.misc.Unsafe U;
    static {
        try {
            Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            U = (sun.misc.Unsafe) f.get(null);
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
            // (what a server's data load does: each item's default components)
            net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(net.minecraft.data.registries.VanillaRegistries.createLookup()).forEach(x -> x.apply());
            // (and the vanilla tags: which fluid is water, what a player climbs ...)
            var pack = net.minecraft.server.packs.repository.ServerPacksSource.createVanillaPackSource();
            try (var res = new net.minecraft.server.packs.resources.MultiPackResourceManager(net.minecraft.server.packs.PackType.SERVER_DATA, List.of(pack))) {
                net.minecraft.tags.TagLoader.loadTagsForExistingRegistries(res, net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(net.minecraft.core.registries.BuiltInRegistries.REGISTRY)).forEach(x -> x.apply());
            }
            mcb.bot.Sw.clientWorld();   // (as the mod does at its start: the client's own switch defaults)
            mcb.mc.BlockFacts.install();
        } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }

    private static final Map<String, net.minecraft.client.KeyMapping> KEYS = new HashMap<>();
    final Minecraft mc = make(Minecraft.class);
    final Level level = make(Level.class);
    final Me me = make(Me.class);
    final Hands hands = make(Hands.class);

    public Client() {
        set(Minecraft.class, "instance", null, mc);
        level.blocks = new HashMap<>();
        level.sky = true;
        set(net.minecraft.world.level.Level.class, "isClientSide", level, true);
        me.said = new ArrayList<>();
        set(LocalPlayer.class, "minecraft", me, mc);
        set(Minecraft.class, "tutorial", mc, make(net.minecraft.client.tutorial.Tutorial.class));
        set(Player.class, "abilities", me, new net.minecraft.world.entity.player.Abilities());
        set(Player.class, "gameProfile", me, new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "me"));
        me.input = new net.minecraft.client.player.ClientInput();
        set(net.minecraft.world.entity.Entity.class, "level", me, level);
        level.chunk = make(Chunk.class);
        level.chunk.of = level;
        level.chunk.section = make(Section.class);
        set(net.minecraft.world.level.chunk.ChunkAccess.class, "blockEntities", level.chunk, new HashMap<>());
        Chunks cs = make(Chunks.class);
        cs.chunk = level.chunk;
        set(ClientLevel.class, "chunkSource", level, cs);
        EntityEquipment eq = new net.minecraft.world.entity.player.PlayerEquipment(me);
        set(net.minecraft.world.entity.LivingEntity.class, "equipment", me, eq);
        Inventory inv = new Inventory(me, eq);
        set(Player.class, "inventory", me, inv);
        InventoryMenu im = new InventoryMenu(inv, true, me);
        set(Player.class, "inventoryMenu", me, im);
        me.containerMenu = im;
        hands.boxes = new LinkedHashMap<>();
        hands.furnaces = new LinkedHashMap<>();
        hands.tableMakes = net.minecraft.world.item.ItemStack.EMPTY;   // (made without its initialisers)
        hands.level = level;
        mc.level = level; mc.player = me; mc.gameMode = hands;
        me.at(new BlockPos(0, 64, 0));
        set(Minecraft.class, "gui", mc, make(net.minecraft.client.gui.Gui.class));
        net.minecraft.client.Options o = make(net.minecraft.client.Options.class);
        for (Field k : net.minecraft.client.Options.class.getDeclaredFields()) if (k.getType() == net.minecraft.client.KeyMapping.class)
            set(net.minecraft.client.Options.class, k.getName(), o, KEYS.computeIfAbsent(k.getName(), n -> new net.minecraft.client.KeyMapping("test." + n, -1, net.minecraft.client.KeyMapping.Category.MISC)));
        set(net.minecraft.client.Options.class, "keyHotbarSlots", o, new net.minecraft.client.KeyMapping[0]);
        set(Minecraft.class, "options", mc, o);
        GatherBaritone.walk = null; GatherBaritone.walking = false; GatherBaritone.calls.clear();
        BaseGuard.clear();
        mcbc.Driver.supplies.clear();
        Storage.last = null;
        GatherRun.current = null;
    }

    public Minecraft mc() { return mc; }
    public LocalPlayer player() { return me; }
    public void put(BlockPos p, BlockState s) { level.blocks.put(p, s); }

    /** What holding the attack on a set-down shulker box does: it is broken and picked up with its contents. */
    void breakBox() {
        BlockPos p = AimFree.digTarget;
        if (p == null || !mc.options.keyAttack.isDown() || !level.getBlockState(p).is(Blocks.SHULKER_BOX)) return;
        level.blocks.put(p, Blocks.AIR.defaultBlockState());
        net.minecraft.world.item.ItemStack box = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHULKER_BOX);
        SimpleContainer in = hands.boxes.remove(p);
        List<net.minecraft.world.item.ItemStack> stacks = new ArrayList<>();
        for (int i = 0; i < in.getContainerSize(); i++) stacks.add(in.getItem(i));
        box.set(net.minecraft.core.component.DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(stacks));
        me.getInventory().add(box);
    }

    /** A chest at p with room for {@code slots} stacks. */
    SimpleContainer chest(BlockPos p) {
        level.blocks.put(p, Blocks.CHEST.defaultBlockState());
        SimpleContainer c = new SimpleContainer(27);
        hands.boxes.put(p, c);
        return c;
    }

    /** The one chunk stands for all: its blocks are the level's. */
    static final class Chunk extends net.minecraft.world.level.chunk.LevelChunk {
        Level of;
        Section section;
        private Chunk() { super(null, (net.minecraft.world.level.ChunkPos) null); }
        @Override public BlockState getBlockState(BlockPos p) { return of.getBlockState(p); }
        @Override public FluidState getFluidState(BlockPos p) { return of.getFluidState(p); }
        @Override public FluidState getFluidState(int x, int y, int z) { return of.getFluidState(new BlockPos(x, y, z)); }
        @Override public int getMinY() { return -64; }
        @Override public int getHeight() { return 384; }
        @Override public net.minecraft.world.level.chunk.LevelChunkSection getSection(int i) { return section; }
        @Override public net.minecraft.world.level.chunk.LevelChunkSection[] getSections() { var a = new net.minecraft.world.level.chunk.LevelChunkSection[24]; java.util.Arrays.fill(a, section); return a; }
    }

    static final class Section extends net.minecraft.world.level.chunk.LevelChunkSection {
        private Section() { super(null, null); }
        @Override public boolean hasFluid() { return true; }
        @Override public boolean hasOnlyAir() { return false; }
    }

    /** Every chunk is loaded (and has no block entities: tests list their containers themselves). */
    static final class Chunks extends net.minecraft.client.multiplayer.ClientChunkCache {
        Chunk chunk;
        private Chunks() { super(null, 0); }
        @Override public net.minecraft.world.level.chunk.LevelChunk getChunk(int x, int z, net.minecraft.world.level.chunk.status.ChunkStatus s, boolean load) { return chunk; }
    }

    static final class Level extends ClientLevel {
        Map<BlockPos, BlockState> blocks;
        boolean sky;
        /** The entities lying about (null: none). */
        List<net.minecraft.world.entity.Entity> entities;
        Chunk chunk;
        /** Other players in the world. */
        List<net.minecraft.client.player.AbstractClientPlayer> others;
        private Level() { super(null, null, null, null, 0, 0, null, false, 0, 0); }
        @Override public BlockState getBlockState(BlockPos p) { return blocks.getOrDefault(p, (p.getY() < 64 ? Blocks.STONE : Blocks.AIR).defaultBlockState()); }
        @Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }
        @Override public BlockEntity getBlockEntity(BlockPos p) { return null; }
        /** Items lying about, for the searches by class (none unless a test puts some). */
        List<net.minecraft.world.entity.Entity> lying;
        @Override public List<net.minecraft.world.entity.Entity> getEntities(net.minecraft.world.entity.Entity e, net.minecraft.world.phys.AABB b, java.util.function.Predicate<? super net.minecraft.world.entity.Entity> t) { return List.of(); }
        @Override public List<net.minecraft.world.phys.shapes.VoxelShape> getEntityCollisions(net.minecraft.world.entity.Entity e, net.minecraft.world.phys.AABB b) { return List.of(); }
        @Override public <T extends net.minecraft.world.entity.Entity> List<T> getEntitiesOfClass(Class<T> c, net.minecraft.world.phys.AABB b, java.util.function.Predicate<? super T> t) {
            List<T> out = new ArrayList<>();
            if (entities != null) for (var e : entities) if (c.isInstance(e) && b.intersects(e.getBoundingBox())) out.add(c.cast(e));
            if (lying != null) for (var e : lying) if (c.isInstance(e) && t.test(c.cast(e))) out.add(c.cast(e));
            return out;
        }
        @Override public net.minecraft.world.level.border.WorldBorder getWorldBorder() { return new net.minecraft.world.level.border.WorldBorder(); }
        @Override public List<net.minecraft.client.player.AbstractClientPlayer> players() { return others == null ? List.of() : others; }
        @Override public long getGameTime() { return 1000; }
        @Override public Iterable<net.minecraft.world.entity.Entity> entitiesForRendering() { return entities == null ? List.of() : entities; }
        @Override public long getOverworldClockTime() { return 1000; }
        net.minecraft.world.Difficulty difficulty;
        @Override public net.minecraft.world.Difficulty getDifficulty() { return difficulty == null ? net.minecraft.world.Difficulty.PEACEFUL : difficulty; }
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim;
        @Override public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension() { return dim == null ? super.dimension() : dim; }
        @Override public boolean isRainingAt(BlockPos p) { return false; }
        @Override public boolean isRaining() { return false; }
        @Override public boolean canSeeSky(BlockPos p) { return sky; }
        @Override public boolean hasChunk(int x, int z) { return true; }
        @Override public boolean hasChunkAt(BlockPos p) { return true; }
        @Override public boolean isLoaded(BlockPos p) { return true; }
        @Override public net.minecraft.world.flag.FeatureFlagSet enabledFeatures() { return net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS; }
        @Override public int getMinY() { return -64; }
        @Override public int getHeight() { return 384; }
        @Override public int getHeight(net.minecraft.world.level.levelgen.Heightmap.Types t, int x, int z) {
            for (int y = 100; y > 0; y--) if (!getBlockState(new BlockPos(x, y, z)).isAir()) return y + 1;
            return 0;
        }
        @Override public net.minecraft.world.item.crafting.RecipeAccess recipeAccess() {
            return new net.minecraft.world.item.crafting.RecipeAccess() {
                @Override public net.minecraft.world.item.crafting.RecipePropertySet propertySet(net.minecraft.resources.ResourceKey<net.minecraft.world.item.crafting.RecipePropertySet> k) {
                    return net.minecraft.world.item.crafting.RecipePropertySet.create(List.of(net.minecraft.world.item.crafting.Ingredient.of(net.minecraft.world.item.Items.COBBLESTONE)));
                }
                @Override public net.minecraft.world.item.crafting.SelectableRecipe.SingleInputSet<net.minecraft.world.item.crafting.StonecutterRecipe> stonecutterRecipes() { return null; }
            };
        }
        @Override public net.minecraft.world.level.block.entity.FuelValues fuelValues() { return FUEL; }
    }

    static final net.minecraft.world.level.block.entity.FuelValues FUEL = net.minecraft.world.level.block.entity.FuelValues.vanillaBurnTimes(net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(net.minecraft.core.registries.BuiltInRegistries.REGISTRY), net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS);

    static final class Me extends LocalPlayer {
        List<String> said;
        boolean dead;
        private Me() { super(null, null, null, null, null, null, false, null); }
        void at(BlockPos p) {
            set(net.minecraft.world.entity.Entity.class, "position", this, new Vec3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5));
            set(net.minecraft.world.entity.Entity.class, "blockPosition", this, p.immutable());
            set(net.minecraft.world.entity.Entity.class, "eyeHeight", this, 1.62f);
            set(net.minecraft.world.entity.Entity.class, "deltaMovement", this, Vec3.ZERO);
            set(net.minecraft.world.entity.Entity.class, "bb", this, new net.minecraft.world.phys.AABB(p.getX() + 0.2, p.getY(), p.getZ() + 0.2, p.getX() + 0.8, p.getY() + 1.8, p.getZ() + 0.8));
        }
        @Override public boolean onClimbable() { return false; }
        @Override public double blockInteractionRange() { return 4.5; }
        boolean air;
        @Override public boolean onGround() { return !air; }
        @Override public boolean isDeadOrDying() { return dead; }
        @Override public boolean isUnderWater() { return false; }
        boolean wet;
        float lost;
        @Override public float getHealth() { return 20 - lost; }
        @Override public boolean isInWater() { return wet; }
        @Override public boolean isInLava() { return false; }
        @Override public boolean isOnFire() { return false; }
        @Override public boolean isCreative() { return false; }
        @Override public boolean isSpectator() { return false; }
        boolean sneaks;
        @Override public boolean isSecondaryUseActive() { return sneaks; }
        @Override public void setYRot(float r) { }
        @Override public void setXRot(float r) { }
        @Override public void updateTutorialInventoryAction(net.minecraft.world.item.ItemStack a, net.minecraft.world.item.ItemStack b, net.minecraft.world.inventory.ClickAction k) { }
        @Override public void swing(InteractionHand h) { }
        @Override public void sendSystemMessage(Component c) { said.add(c.getString()); }
        int closes;
        @Override public void closeContainer() { closes++; containerMenu = inventoryMenu; }
    }

    /** The click sender: applies each click to the real menu, as the client itself does before the server answers. */
    static final class Hands extends MultiPlayerGameMode {
        Map<BlockPos, SimpleContainer> boxes, furnaces;
        int ids, clicks;
        /** Puts back what clicks in a screen did that the server had left already (null: there were none). */
        Runnable lost;
        /** Shift-clicks on a furnace's output. */
        int takes;
        /** What the crafting table gives for anything in its grid. */
        net.minecraft.world.item.ItemStack tableMakes = net.minecraft.world.item.ItemStack.EMPTY;
        /** The screen opens at once, or after {@link #delay} ticks. */
        private InteractionResult open(LocalPlayer p, java.util.function.IntFunction<AbstractContainerMenu> menu) {
            int id = ++ids;
            if (delay <= 0) { p.containerMenu = menu.apply(id); return InteractionResult.SUCCESS; }
            if (due == null) due = new ArrayList<>();
            due.add(new Object[] {now + delay, id, menu});
            return InteractionResult.SUCCESS;
        }
        /** A later use click opens another screen on the server before these clicks get there: it drops them. The client shows them until that screen comes. */
        private void dropped(AbstractContainerMenu m, Player p) {
            if (delay <= 0 || m == p.inventoryMenu || m.containerId == ids || lost != null) return;
            Map<net.minecraft.world.Container, List<net.minecraft.world.item.ItemStack>> was = new java.util.IdentityHashMap<>();
            for (var s : m.slots) if (!was.containsKey(s.container)) {
                List<net.minecraft.world.item.ItemStack> l = new ArrayList<>();
                for (int i = 0; i < s.container.getContainerSize(); i++) l.add(s.container.getItem(i).copy());
                was.put(s.container, l);
            }
            lost = () -> was.forEach((c, l) -> { for (int i = 0; i < l.size(); i++) c.setItem(i, l.get(i)); });
        }
        /** The blocks clicked with the use button, in order. */
        List<BlockPos> used;
        Level level;
        /** A block item used where no container is (a test's placing). */
        java.util.function.Consumer<BlockHitResult> place;
        /** Ticks from a click to the menu (0: at once); {@link #tick} opens what is due. */
        int delay, now;
        List<Object[]> due;
        void tick(LocalPlayer p) {
            now++;
            if (due != null && !due.isEmpty() && (Integer) due.get(0)[0] <= now) {
                Object[] d = due.remove(0);
                if (lost != null) { lost.run(); lost = null; }   // (a new screen comes with what the server really has)
                if (d[2] instanceof java.util.function.IntFunction<?> f) p.containerMenu = (AbstractContainerMenu) f.apply((Integer) d[1]);
                else p.containerMenu = ChestMenu.threeRows((Integer) d[1], p.getInventory(), (SimpleContainer) d[2]);
            }
        }
        private Hands() { super(null, null); }
        /** What a break leads to (the test's world), for the blocks the guard lets through (the mixin's part, not applied here). */
        java.util.function.Consumer<BlockPos> onBreak;
        @Override public boolean startDestroyBlock(BlockPos p, Direction face) {
            if (!BaseGuard.allowsBreak(p)) return false;
            if (onBreak != null) onBreak.accept(p.immutable());
            return true;
        }
        @Override public void handleContainerInput(int id, int slot, int button, ContainerInput in, Player p) {
            clicks++;
            if (p.containerMenu.containerId != id) return;   // (as the game does: clicks for a menu that is not the open one are dropped)
            AbstractContainerMenu m = p.containerMenu;
            dropped(m, p);
            if (m instanceof net.minecraft.world.inventory.FurnaceMenu && slot == 2 && in == ContainerInput.QUICK_MOVE) takes++;
            m.clicked(slot, button, in, p);
            if (m instanceof net.minecraft.world.inventory.CraftingMenu) {
                boolean any = false;
                for (int i = 1; i <= 9; i++) any |= !m.getSlot(i).getItem().isEmpty();
                m.getSlot(0).set(any ? tableMakes.copy() : net.minecraft.world.item.ItemStack.EMPTY);
            }
            // (the result of a hand craft comes from the server: here, 4 planks for a log)
            if (m == p.inventoryMenu) {
                boolean log = false;
                for (int i = 1; i <= 4; i++) if (m.getSlot(i).getItem().is(net.minecraft.world.item.Items.OAK_LOG)) log = true;
                m.getSlot(0).set(log ? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS, 4) : net.minecraft.world.item.ItemStack.EMPTY);
            }
        }
        /** The block in hand goes against the face clicked, if there is room. */
        private InteractionResult putDown(LocalPlayer p, BlockHitResult hit) {
            BlockPos to = hit.getBlockPos().relative(hit.getDirection());
            if (!(p.getMainHandItem().getItem() instanceof net.minecraft.world.item.BlockItem b) || !p.level().getBlockState(to).canBeReplaced()) return InteractionResult.PASS;
            ((Level) p.level()).blocks.put(to, b.getBlock().defaultBlockState());
            if (b.getBlock() == Blocks.FURNACE) furnaces.put(to, new SimpleContainer(3));
            p.getMainHandItem().shrink(1);
            return InteractionResult.SUCCESS;
        }
        @Override public InteractionResult useItemOn(LocalPlayer p, InteractionHand h, BlockHitResult hit) {
            if (used == null) used = new ArrayList<>();
            used.add(hit.getBlockPos());
            // (as the game does: sneaking with something in either hand the item is used, and the block does not open)
            if (p.isSecondaryUseActive() && !(p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty())) return putDown(p, hit);
            if (p.level().getBlockState(hit.getBlockPos()).is(Blocks.CRAFTING_TABLE)) return open(p, id -> new net.minecraft.world.inventory.CraftingMenu(id, p.getInventory(), net.minecraft.world.inventory.ContainerLevelAccess.NULL));
            SimpleContainer f = furnaces.get(hit.getBlockPos());
            if (f != null) return open(p, id -> new net.minecraft.world.inventory.FurnaceMenu(id, p.getInventory(), f, new net.minecraft.world.inventory.SimpleContainerData(4)));
            SimpleContainer c = boxes.get(hit.getBlockPos());
            if (c == null && place != null) { place.accept(hit); return InteractionResult.SUCCESS; }
            BlockPos above = hit.getBlockPos().above();
            if (c == null && level != null && hit.getDirection() == Direction.UP && p.getInventory().getSelectedItem().is(net.minecraft.world.item.Items.CHEST) && level.getBlockState(above).isAir()) {
                level.blocks.put(above, Blocks.CHEST.defaultBlockState());   // (a chest put down on the block clicked)
                boxes.put(above, new SimpleContainer(27));
                p.getInventory().getSelectedItem().shrink(1);
                return InteractionResult.SUCCESS;
            }
            var held = p.getInventory().getSelectedItem();
            if (c == null && level != null && hit.getDirection() == Direction.UP && ShulkerCache.isBox(held) && level.getBlockState(above).isAir()) {
                level.blocks.put(above, Blocks.SHULKER_BOX.defaultBlockState());   // (a shulker box set down, with what it holds)
                SimpleContainer in = new SimpleContainer(27);
                int i = 0;
                for (var s : ShulkerCache.inside(held)) in.setItem(i++, s.copy());
                boxes.put(above, in);
                held.shrink(1);
                return InteractionResult.SUCCESS;
            }
            if (c == null) return putDown(p, hit);
            if (delay > 0) { if (due == null) due = new ArrayList<>(); due.add(new Object[] {now + delay, ++ids, c}); return InteractionResult.SUCCESS; }
            p.containerMenu = ChestMenu.threeRows(++ids, p.getInventory(), c);
            return InteractionResult.SUCCESS;
        }
    }

    // ---- a run and its actions (private in GatherRun)

    GatherRun run(BlockPos home, Map<String, Integer> goal, Storage st) {
        try {
            Constructor<?> k = GatherRun.class.getDeclaredConstructors()[0];
            k.setAccessible(true);
            GatherRun r = (GatherRun) k.newInstance("test", new Schem(1, 1, 1, new char[1]), home.offset(1, 0, 1), home, new LinkedHashMap<>(goal), new LinkedHashMap<>(), null, st);
            r.startMs = System.currentTimeMillis();
            return r;
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    /** 1 log -> 4 planks, as the game's recipe. */
    static net.minecraft.world.item.crafting.Recipe<?> shapeless(net.minecraft.world.item.crafting.Ingredient in) {
        var r = make(net.minecraft.world.item.crafting.ShapelessRecipe.class);
        set(net.minecraft.world.item.crafting.ShapelessRecipe.class, "ingredients", r, List.of(in));
        return r;
    }

    /** The planner's facts for a few recipes and no natural source. */
    static GameFacts facts(mcb.gather.Recipe... recipes) {
        try {
            Constructor<?> k = GameFacts.class.getDeclaredConstructors()[0];
            k.setAccessible(true);
            return (GameFacts) k.newInstance(new mcb.gather.Planner(List.of(recipes), Map.of(), Map.of()));
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    GatherRun run(BlockPos home, Map<String, Integer> goal, Storage st, GameFacts facts) {
        GatherRun r = run(home, goal, st);
        set(GatherRun.class, "facts", r, facts);
        GatherRun.current = r;
        return r;
    }

    /** Runs the run's own tick until it stops or {@code max} ticks have gone. */
    void ticks(GatherRun r, int max) {
        for (int i = 0; i < max && GatherRun.current == r; i++) GatherRun.tick(mc);
    }

    /** One action, ticked until it ends (or {@code max} ticks): its result, or null. */
    String play(Object action, int max) {
        try {
            java.lang.reflect.Method tick = null;
            for (Class<?> k = action.getClass(); tick == null; k = k.getSuperclass())   // (an action may inherit it)
                try { tick = k.getDeclaredMethod("tick", Minecraft.class); } catch (NoSuchMethodException e) { if (k.getSuperclass() == null) throw e; }
            tick.setAccessible(true);
            for (int i = 0; i < max; i++) { String r = (String) tick.invoke(action, mc); if (r != null) return r; }
            return null;
        } catch (ReflectiveOperationException e) { throw new AssertionError(e.getCause() != null ? e.getCause() : e); }
    }

    static Object action(GatherRun r, String cls, Object... args) {
        try {
            Constructor<?> k = Class.forName("mcbc.gather.GatherRun$" + cls).getDeclaredConstructors()[0];
            k.setAccessible(true);
            Object[] a = new Object[args.length + 1];
            a[0] = r;
            System.arraycopy(args, 0, a, 1, args.length);
            return k.newInstance(a);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e.getCause() != null ? e.getCause() : e); }
    }

    @SuppressWarnings("unchecked") static <T> T make(Class<T> c) {
        try { return (T) U.allocateInstance(c); } catch (InstantiationException e) { throw new AssertionError(e); }
    }

    static Object get(Class<?> c, String f, Object o) {
        try { Field x = c.getDeclaredField(f); x.setAccessible(true); return x.get(o); } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    @SuppressWarnings("deprecation") static void set(Class<?> c, String f, Object o, Object v) {
        try {
            Field x = c.getDeclaredField(f);
            boolean st = java.lang.reflect.Modifier.isStatic(x.getModifiers());
            Object base = st ? U.staticFieldBase(x) : o;
            long off = st ? U.staticFieldOffset(x) : U.objectFieldOffset(x);
            if (v != null && !x.getType().isPrimitive() && !x.getType().isInstance(v)) throw new AssertionError(c.getName() + "." + f + " is a " + x.getType().getName() + ", not a " + v.getClass().getName());   // (Unsafe does not look: the JVM would crash later)
            if (x.getType() == long.class) U.putLong(base, off, (Long) v); else if (x.getType() == int.class) U.putInt(base, off, (Integer) v); else if (x.getType() == float.class) U.putFloat(base, off, (Float) v); else if (x.getType() == boolean.class) U.putBoolean(base, off, (Boolean) v); else U.putObject(base, off, v);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
}
