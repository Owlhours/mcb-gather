package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Where things grow by the seed. The test server's world is flat, all plains; a seed given by hand means a normal overworld. */
class SeedMapTest {
    @AfterEach
    void off() { SeedMap.manualSeed = null; }

    /** The same seed, another world: here the flat one after a normal one. */
    @Test
    void anotherWorldWithTheSameSeedIsAnotherWorld() {
        Minecraft mc = TestClient.install(true);
        SeedMap.manualSeed = 2626L;
        SeedMap.knows(mc, List.of("oak_log"));   // (whatever world was asked about before is forgotten)
        SeedMap.manualSeed = TestServer.level().getSeed();
        assertFalse(SeedMap.find(mc, List.of("acacia_log"), 0, 0, 6000).join().isEmpty(), "a normal world has savannas");
        SeedMap.manualSeed = null;
        assertEquals(List.of(), SeedMap.find(mc, List.of("acacia_log"), 0, 0, 6000).join(), "all plains here");
    }

    @Test
    void snowyBeachesHaveSand() {
        assertTrue(SeedMap.grows(TestServer.level().registryAccess().lookupOrThrow(Registries.BIOME)).get("sand").contains("snowy_beach"));
    }

    /** A grove on a mountain top, which is another biome at the heights 72 and 110. */
    @Test
    void aGroveOnAMountainIsFound() {
        long seed = 2626;
        int x = -4528, z = 5712;
        var reg = VanillaRegistries.createLookup();
        var rs = RandomState.create(reg, NoiseGeneratorSettings.OVERWORLD, seed);
        var src = MultiNoiseBiomeSource.createFromPreset(reg.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST).getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD));
        var gen = new NoiseBasedChunkGenerator(src, reg.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD));
        int top = gen.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, LevelHeightAccessor.create(-64, 384), rs);
        assertEquals("grove", src.getNoiseBiome(x >> 2, top >> 2, z >> 2, rs.sampler()).unwrapKey().orElseThrow().identifier().getPath(), "the ground, y " + top);
        Minecraft mc = TestClient.install(true);
        SeedMap.manualSeed = seed;
        var found = SeedMap.find(mc, List.of("spruce_log"), x, z, 512).join();
        assertEquals(0, found.get(0).dist(), "standing in it: " + found);
    }

    @Test
    void nothingIsKnownOfTheNether() {
        Minecraft mc = TestClient.install(true);
        assertTrue(SeedMap.knows(mc, List.of("oak_log")));
        TestClient.set(mc.level, "dimension", Level.NETHER);
        assertFalse(SeedMap.knows(mc, List.of("oak_log")));
        assertEquals(List.of(), SeedMap.find(mc, List.of("oak_log"), 0, 0, 64).join());
    }
}
