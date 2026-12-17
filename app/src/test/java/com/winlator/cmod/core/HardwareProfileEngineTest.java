package com.winlator.cmod.core;

import com.winlator.cmod.box64.Box64Preset;
import com.winlator.cmod.container.Container;
import com.winlator.cmod.core.HardwareProfileEngine.GpuVendor;
import com.winlator.cmod.core.HardwareProfileEngine.HardwareSnapshot;
import com.winlator.cmod.core.HardwareProfileEngine.ProfileMode;
import com.winlator.cmod.core.HardwareProfileEngine.ProfileRecommendation;
import com.winlator.cmod.core.HardwareProfileEngine.RamTier;
import com.winlator.cmod.fexcore.FEXCorePreset;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

public class HardwareProfileEngineTest {

    private static HardwareSnapshot s20FeSnapdragon() {
        return new HardwareSnapshot(
                "SM8250 kona",
                "Adreno (TM) 650",
                "1.1.128",
                5628L,
                new int[]{1804800, 1804800, 1804800, 1804800, 2419200, 2419200, 2419200, 2841600},
                true,
                DefaultVersion.WRAPPER_ADRENO
        );
    }

    @Test
    public void detectsS20FeSnapdragonAndProfiles() {
        HardwareSnapshot hw = s20FeSnapdragon();
        assertEquals(GpuVendor.ADRENO, hw.gpuVendor);
        assertEquals(650, hw.adrenoSeries);
        assertEquals(RamTier.MID, hw.ramTier);
        assertTrue(hw.hasBigLittleTopology());
        assertEquals(Arrays.asList(4, 5, 6, 7), hw.performanceCoreIndices);

        ProfileRecommendation auto = HardwareProfileEngine.recommend(hw, ProfileMode.AUTO);
        assertEquals("freedreno", auto.graphicsDriver);
        assertEquals(DefaultVersion.WRAPPER_ADRENO, auto.driverVersion);
        assertEquals("1280x720", auto.screenSize);
        assertEquals("dxvk+vkd3d", auto.dxwrapper);
        assertTrue(auto.dxwrapperConfig.contains("version=2.3.1"));
        assertTrue(auto.dxwrapperConfig.contains("videoMemorySize=2048"));
        assertEquals(FEXCorePreset.INTERMEDIATE, auto.fexcorePreset);
        assertTrue(auto.envVars.contains("FD_MESA_DEBUG=hiprio,sysmem"));
        assertFalse(auto.envVars.contains("TU_DEBUG"));

        ProfileRecommendation perf = HardwareProfileEngine.recommend(hw, ProfileMode.PERFORMANCE);
        assertEquals("960x544", perf.screenSize);
        assertEquals(FEXCorePreset.PERFORMANCE, perf.fexcorePreset);
        assertEquals(Box64Preset.PERFORMANCE, perf.box64Preset);
        assertEquals(Container.STARTUP_SELECTION_AGGRESSIVE, perf.startupSelection);
        assertEquals("4,5,6,7", perf.cpuListWoW64);
        assertTrue(perf.graphicsDriverConfig.contains("presentMode=immediate"));
        assertTrue(perf.envVars.contains("vblank_mode=0"));

        ProfileRecommendation compat = HardwareProfileEngine.recommend(hw, ProfileMode.COMPATIBILITY);
        assertEquals("1280x720", compat.screenSize);
        assertEquals(FEXCorePreset.COMPATIBILITY, compat.fexcorePreset);
        assertEquals(Box64Preset.COMPATIBILITY, compat.box64Preset);
        assertTrue(compat.dxwrapperConfig.contains("async=0"));
        assertTrue(compat.dxwrapperConfig.contains("ddrawrapper=wined3d"));
        assertFalse(compat.syncCpuTopology);
        assertEquals("0,1,2,3,4,5,6,7", compat.cpuListWoW64);

        ProfileRecommendation gfx = HardwareProfileEngine.recommend(hw, ProfileMode.GRAPHICS);
        assertEquals("1280x720", gfx.screenSize);
        assertEquals(2, gfx.rendererFilterMode);
        assertTrue(gfx.graphicsDriverConfig.contains("bcnEmulation=full"));
        assertTrue(gfx.graphicsDriverConfig.contains("bcnEmulationCache=1"));
    }

    @Test
    public void detectsMaliAndFallsBackSafely() {
        HardwareSnapshot mali = new HardwareSnapshot(
                "MT6893",
                "Mali-G77 MC9",
                "1.1.190",
                8192L,
                new int[]{2000000, 2000000, 2000000, 2000000, 2600000, 2600000, 2600000, 3000000},
                false,
                DefaultVersion.WRAPPER
        );
        assertEquals(GpuVendor.MALI, mali.gpuVendor);
        assertEquals(77, mali.maliSeries);
        assertEquals(RamTier.HIGH, mali.ramTier);

        ProfileRecommendation auto = HardwareProfileEngine.recommend(mali, ProfileMode.AUTO);
        assertEquals("wrapper", auto.graphicsDriver);
        assertEquals("System", auto.driverVersion);
        assertTrue(auto.dxwrapperConfig.contains("version=1.10.3"));
        assertTrue(auto.graphicsDriverConfig.contains("bcnEmulationType=software"));
        assertFalse(auto.envVars.contains("FD_MESA_DEBUG"));

        ProfileRecommendation gfx = HardwareProfileEngine.recommend(mali, ProfileMode.GRAPHICS);
        assertEquals(3, gfx.rendererFilterMode);
    }

    @Test
    public void keepsWrapperOnAdreno825AndScalesFlagshipAdreno() {
        HardwareSnapshot adreno825 = new HardwareSnapshot(
                "SM8735",
                "Adreno (TM) 825",
                "1.3.290",
                12288L,
                new int[]{2000000, 2000000, 3000000, 3000000},
                true,
                DefaultVersion.WRAPPER_ADRENO
        );
        ProfileRecommendation auto825 = HardwareProfileEngine.recommend(adreno825, ProfileMode.AUTO);
        assertEquals("wrapper", auto825.graphicsDriver);

        HardwareSnapshot adreno750 = new HardwareSnapshot(
                "SM8650",
                "Adreno (TM) 750",
                "1.3.277",
                12288L,
                new int[]{2265600, 2265600, 3148800, 3148800, 3148800, 3302400},
                true,
                DefaultVersion.WRAPPER_ADRENO
        );
        ProfileRecommendation gfx750 = HardwareProfileEngine.recommend(adreno750, ProfileMode.GRAPHICS);
        assertEquals("freedreno", gfx750.graphicsDriver);
        assertEquals("1920x1080", gfx750.screenSize);
        assertTrue(gfx750.dxwrapperConfig.contains("videoMemorySize=4096"));
        assertTrue(gfx750.envVars.contains("MESA_SHADER_CACHE_MAX_SIZE=1024MB"));
    }

    @Test
    public void handlesLowRamPowerVrAndContainerJson() throws Exception {
        HardwareSnapshot lowPowerVr = new HardwareSnapshot(
                "MT6765",
                "PowerVR Rogue GE8320",
                "1.0.0",
                3800L,
                new int[]{1800000, 1800000, 2300000, 2300000},
                false,
                DefaultVersion.WRAPPER
        );
        assertEquals(GpuVendor.POWERVR, lowPowerVr.gpuVendor);
        assertEquals(RamTier.LOW, lowPowerVr.ramTier);
        assertFalse(lowPowerVr.supportsVulkan11Plus());

        ProfileRecommendation compat = HardwareProfileEngine.recommend(lowPowerVr, ProfileMode.COMPATIBILITY);
        assertEquals("wined3d", compat.dxwrapper);
        assertEquals("960x544", compat.screenSize);
        assertTrue(compat.envVars.contains("MESA_SHADER_CACHE_MAX_SIZE=256MB"));

        JSONObject json = new JSONObject();
        HardwareProfileEngine.recommend(s20FeSnapdragon(), ProfileMode.PERFORMANCE)
                .applyToContainerJson(json, true);
        assertEquals("FEXCore", json.getString("emulator"));
        assertEquals(FEXCorePreset.PERFORMANCE, json.getString("fexcorePreset"));
        assertEquals("performance", json.getJSONObject("extraData").getString(HardwareProfileEngine.EXTRA_HARDWARE_PROFILE));
    }
}
