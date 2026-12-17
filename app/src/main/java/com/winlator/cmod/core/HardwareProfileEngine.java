package com.winlator.cmod.core;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;

import com.winlator.cmod.box64.Box64Preset;
import com.winlator.cmod.container.Container;
import com.winlator.cmod.fexcore.FEXCorePreset;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects Android SoC, GPU, RAM and CPU big.LITTLE topology and derives
 * tailored Winlator container/shortcut configurations for Auto, Performance,
 * Compatibility and Graphics profiles.
 */
public final class HardwareProfileEngine {
    public static final String EXTRA_HARDWARE_PROFILE = "hardwareProfile";
    private static final Pattern ADRENO_NUMBER = Pattern.compile("adreno[^0-9]*([0-9]{3,4})", Pattern.CASE_INSENSITIVE);
    private static final Pattern MALI_NUMBER = Pattern.compile("(?:mali|immortalis)[^0-9]*([0-9]{2,4})", Pattern.CASE_INSENSITIVE);

    private HardwareProfileEngine() {}

    public enum ProfileMode {
        AUTO("auto"),
        PERFORMANCE("performance"),
        COMPATIBILITY("compatibility"),
        GRAPHICS("graphics");

        public final String id;

        ProfileMode(String id) {
            this.id = id;
        }

        public static ProfileMode fromId(String value) {
            if (value == null) return AUTO;
            String normalized = value.trim().toLowerCase(Locale.ROOT);
            for (ProfileMode mode : values()) {
                if (mode.id.equals(normalized)) return mode;
            }
            return AUTO;
        }
    }

    public enum GpuVendor {
        ADRENO,
        MALI,
        XCLIPSE,
        POWERVR,
        UNKNOWN
    }

    public enum RamTier {
        LOW,
        MID,
        HIGH
    }

    public static final class HardwareSnapshot {
        public final String socModel;
        public final String gpuRenderer;
        public final GpuVendor gpuVendor;
        public final int adrenoSeries;
        public final int maliSeries;
        public final String vulkanVersion;
        public final long totalRamMb;
        public final RamTier ramTier;
        public final int cpuCoreCount;
        public final int[] cpuMaxFreqsKhz;
        public final List<Integer> performanceCoreIndices;
        public final List<Integer> allCoreIndices;
        public final boolean turnipSupported;
        public final String preferredAdrenoDriver;

        public HardwareSnapshot(
                String socModel,
                String gpuRenderer,
                String vulkanVersion,
                long totalRamMb,
                int[] cpuMaxFreqsKhz,
                boolean turnipSupported,
                String preferredAdrenoDriver
        ) {
            this.socModel = socModel == null ? "" : socModel.trim();
            this.gpuRenderer = gpuRenderer == null ? "" : gpuRenderer.trim();
            this.vulkanVersion = vulkanVersion == null ? "" : vulkanVersion.trim();
            this.totalRamMb = Math.max(0L, totalRamMb);
            this.ramTier = classifyRam(this.totalRamMb);
            this.gpuVendor = detectGpuVendor(this.gpuRenderer, this.socModel);
            this.adrenoSeries = this.gpuVendor == GpuVendor.ADRENO ? extractAdrenoSeries(this.gpuRenderer) : 0;
            this.maliSeries = this.gpuVendor == GpuVendor.MALI ? extractMaliSeries(this.gpuRenderer) : 0;
            this.cpuMaxFreqsKhz = cpuMaxFreqsKhz != null && cpuMaxFreqsKhz.length > 0
                    ? Arrays.copyOf(cpuMaxFreqsKhz, cpuMaxFreqsKhz.length)
                    : new int[Math.max(1, Runtime.getRuntime().availableProcessors())];
            this.cpuCoreCount = this.cpuMaxFreqsKhz.length;
            this.allCoreIndices = buildAllCoreIndices(this.cpuCoreCount);
            this.performanceCoreIndices = detectPerformanceCores(this.cpuMaxFreqsKhz);
            this.turnipSupported = turnipSupported;
            this.preferredAdrenoDriver = (preferredAdrenoDriver == null || preferredAdrenoDriver.isEmpty())
                    ? DefaultVersion.WRAPPER
                    : preferredAdrenoDriver;
        }

        public boolean isAdreno825() {
            return OpenGLDriverDefaults.isAdreno825(gpuRenderer, socModel);
        }

        public boolean hasBigLittleTopology() {
            return performanceCoreIndices.size() < allCoreIndices.size() && !performanceCoreIndices.isEmpty();
        }

        public boolean supportsVulkan11Plus() {
            if (vulkanVersion.isEmpty()) return gpuVendor == GpuVendor.ADRENO || gpuVendor == GpuVendor.XCLIPSE;
            String[] parts = vulkanVersion.split("\\.");
            if (parts.length < 2) return true;
            try {
                int major = Integer.parseInt(parts[0].replaceAll("[^0-9]", ""));
                int minor = Integer.parseInt(parts[1].replaceAll("[^0-9]", ""));
                return major > 1 || (major == 1 && minor >= 1);
            } catch (NumberFormatException ignored) {
                return true;
            }
        }

        public String summaryLabel() {
            String gpuLabel = gpuRenderer.isEmpty() ? gpuVendor.name() : gpuRenderer;
            long ramGb = totalRamMb > 0 ? Math.max(1L, Math.round(totalRamMb / 1024.0)) : 0L;
            String ramLabel = ramGb > 0 ? (ramGb + " GB RAM") : "RAM ?";
            String cpuLabel = hasBigLittleTopology()
                    ? cpuCoreCount + " cores (" + performanceCoreIndices.size() + " big)"
                    : cpuCoreCount + " cores";
            return gpuLabel + " • " + ramLabel + " • " + cpuLabel;
        }
    }

    public static final class ProfileRecommendation {
        public final ProfileMode profile;
        public final String screenSize;
        public final String graphicsDriver;
        public final String driverVersion;
        public final String graphicsDriverConfig;
        public final String renderer;
        public final String rendererPresentMode;
        public final int rendererFilterMode;
        public final String dxwrapper;
        public final String dxwrapperConfig;
        public final String box64Preset;
        public final String fexcorePreset;
        public final String audioDriver;
        public final byte startupSelection;
        public final boolean syncCpuTopology;
        public final boolean forceSsbs;
        public final String cpuList;
        public final String cpuListWoW64;
        public final String envVars;

        public ProfileRecommendation(
                ProfileMode profile,
                String screenSize,
                String graphicsDriver,
                String driverVersion,
                String graphicsDriverConfig,
                String renderer,
                String rendererPresentMode,
                int rendererFilterMode,
                String dxwrapper,
                String dxwrapperConfig,
                String box64Preset,
                String fexcorePreset,
                String audioDriver,
                byte startupSelection,
                boolean syncCpuTopology,
                boolean forceSsbs,
                String cpuList,
                String cpuListWoW64,
                String envVars
        ) {
            this.profile = profile;
            this.screenSize = screenSize;
            this.graphicsDriver = graphicsDriver;
            this.driverVersion = driverVersion;
            this.graphicsDriverConfig = graphicsDriverConfig;
            this.renderer = renderer;
            this.rendererPresentMode = rendererPresentMode;
            this.rendererFilterMode = rendererFilterMode;
            this.dxwrapper = dxwrapper;
            this.dxwrapperConfig = dxwrapperConfig;
            this.box64Preset = box64Preset;
            this.fexcorePreset = fexcorePreset;
            this.audioDriver = audioDriver;
            this.startupSelection = startupSelection;
            this.syncCpuTopology = syncCpuTopology;
            this.forceSsbs = forceSsbs;
            this.cpuList = cpuList;
            this.cpuListWoW64 = cpuListWoW64;
            this.envVars = envVars;
        }

        public void applyToContainerJson(JSONObject data, boolean arm64EC) throws JSONException {
            data.put("screenSize", screenSize);
            data.put("envVars", envVars);
            data.put("cpuList", cpuList);
            data.put("cpuListWoW64", cpuListWoW64);
            data.put("syncCpuTopology", syncCpuTopology);
            data.put("graphicsDriver", graphicsDriver);
            data.put("graphicsDriverConfig", graphicsDriverConfig);
            data.put("rendererNative", false);
            data.put("rendererPresentMode", rendererPresentMode);
            data.put("rendererFilterMode", rendererFilterMode);
            data.put("dxwrapper", dxwrapper);
            data.put("dxwrapperConfig", dxwrapperConfig);
            data.put("audioDriver", audioDriver);
            data.put("emulator", arm64EC ? "FEXCore" : "Box64");
            data.put("box64Version", arm64EC ? DefaultVersion.WOWBOX64 : DefaultVersion.BOX64);
            data.put("box64Preset", box64Preset);
            data.put("fexcoreVersion", DefaultVersion.FEXCORE);
            data.put("fexcorePreset", fexcorePreset);
            data.put("startupSelection", startupSelection);
            data.put("forceSsbs", forceSsbs);

            JSONObject extraData = data.optJSONObject("extraData");
            if (extraData == null) extraData = new JSONObject();
            extraData.put(EXTRA_HARDWARE_PROFILE, profile.id);
            extraData.put("openGlDefaultInitialized", "1");
            extraData.put("autoMesaGlVersionOverride", "0");
            extraData.put("useDisplayX", "0");
            data.put("extraData", extraData);
        }
    }

    public static HardwareSnapshot detect(Context context) {
        String soc = buildSocString();
        String renderer = "";
        String vulkan = "";
        boolean turnip = false;
        String driver = DefaultVersion.WRAPPER;

        if (context != null) {
            try {
                renderer = GPUInformation.getRenderer(null, context);
            } catch (Throwable ignored) {}
            try {
                vulkan = GPUInformation.getVulkanVersion(null, context);
            } catch (Throwable ignored) {}
            try {
                if (GPUInformation.isDriverSupported(DefaultVersion.WRAPPER_ADRENO, context)) {
                    turnip = true;
                    driver = DefaultVersion.WRAPPER_ADRENO;
                }
            } catch (Throwable ignored) {}
        }

        long ramMb = readTotalRamMb(context);
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        int[] maxFreqs = readCpuMaxFreqsKhz(cores);
        return new HardwareSnapshot(soc, renderer, vulkan, ramMb, maxFreqs, turnip, driver);
    }

    public static ProfileRecommendation recommend(HardwareSnapshot hw, ProfileMode mode) {
        ProfileMode resolvedMode = mode == null ? ProfileMode.AUTO : mode;
        boolean useFreedreno = hw.gpuVendor == GpuVendor.ADRENO && hw.turnipSupported && !hw.isAdreno825();
        String graphicsDriver = useFreedreno ? "freedreno" : Container.DEFAULT_GRAPHICS_DRIVER;
        String driverVersion = (hw.gpuVendor == GpuVendor.ADRENO && hw.turnipSupported)
                ? hw.preferredAdrenoDriver
                : DefaultVersion.WRAPPER;

        String screenSize = chooseScreenSize(hw, resolvedMode);
        String dxvkVersion = chooseDxvkVersion(hw, resolvedMode);
        String dxwrapper = chooseDxWrapper(hw, resolvedMode);
        String vkd3dVersion = chooseVkd3dVersion(hw, resolvedMode);
        String vkd3dLevel = "12_1";
        String ddrawWrapper = (resolvedMode == ProfileMode.COMPATIBILITY) ? "wined3d" : Container.DEFAULT_DDRAWRAPPER;
        String videoMemMb = chooseVideoMemoryMb(hw, resolvedMode);
        String maxDeviceMemMb = chooseMaxDeviceMemoryMb(hw, resolvedMode);
        String gpuSpoofName = chooseGpuSpoofName(hw);

        String presentMode;
        String rendererPresentMode;
        boolean syncFrame = false;
        boolean disablePresentWait;
        int filterMode;
        String async;
        String asyncCache;
        String strictMath;
        String bcnEmulation;
        String bcnType;
        String bcnCache;
        String boxPreset;
        String fexPreset;
        byte startupSelection;
        boolean syncCpuTopology;
        String cpuList = joinInts(hw.allCoreIndices);
        String cpuListWoW64;

        switch (resolvedMode) {
            case PERFORMANCE:
                presentMode = "immediate";
                rendererPresentMode = "mailbox";
                disablePresentWait = true;
                filterMode = 0;
                async = "1";
                asyncCache = "0";
                strictMath = "0";
                bcnEmulation = hw.gpuVendor == GpuVendor.MALI ? "partial" : "auto";
                bcnType = hw.gpuVendor == GpuVendor.MALI ? "software" : "compute";
                bcnCache = "0";
                boxPreset = Box64Preset.PERFORMANCE;
                fexPreset = FEXCorePreset.PERFORMANCE;
                startupSelection = Container.STARTUP_SELECTION_AGGRESSIVE;
                syncCpuTopology = hw.hasBigLittleTopology();
                cpuListWoW64 = hw.hasBigLittleTopology() ? joinInts(hw.performanceCoreIndices) : cpuList;
                break;

            case COMPATIBILITY:
                presentMode = "fifo";
                rendererPresentMode = "fifo";
                disablePresentWait = false;
                filterMode = 0;
                async = "0";
                asyncCache = "0";
                strictMath = "1";
                bcnEmulation = hw.gpuVendor == GpuVendor.ADRENO ? "auto" : "partial";
                bcnType = hw.gpuVendor == GpuVendor.MALI ? "software" : "compute";
                bcnCache = "0";
                boxPreset = Box64Preset.COMPATIBILITY;
                fexPreset = FEXCorePreset.COMPATIBILITY;
                startupSelection = Container.STARTUP_SELECTION_ESSENTIAL;
                syncCpuTopology = false;
                cpuListWoW64 = cpuList;
                break;

            case GRAPHICS:
                presentMode = "mailbox";
                rendererPresentMode = "mailbox";
                disablePresentWait = false;
                filterMode = hw.gpuVendor == GpuVendor.ADRENO ? 2 : 3;
                async = "1";
                asyncCache = "0";
                strictMath = "1";
                bcnEmulation = hw.ramTier == RamTier.LOW ? "auto" : "full";
                bcnType = hw.gpuVendor == GpuVendor.MALI ? "software" : "compute";
                bcnCache = "1";
                boxPreset = Box64Preset.INTERMEDIATE;
                fexPreset = FEXCorePreset.INTERMEDIATE;
                startupSelection = Container.STARTUP_SELECTION_ESSENTIAL;
                syncCpuTopology = hw.hasBigLittleTopology();
                cpuListWoW64 = cpuList;
                break;

            case AUTO:
            default:
                presentMode = "mailbox";
                rendererPresentMode = "fifo";
                disablePresentWait = false;
                filterMode = 0;
                async = (hw.gpuVendor == GpuVendor.ADRENO && (hw.adrenoSeries == 0 || hw.adrenoSeries >= 640)) ? "1" : "0";
                asyncCache = "0";
                strictMath = "1";
                bcnEmulation = hw.gpuVendor == GpuVendor.MALI ? "partial" : "auto";
                bcnType = hw.gpuVendor == GpuVendor.MALI ? "software" : "compute";
                bcnCache = "0";
                boxPreset = hw.ramTier == RamTier.LOW ? Box64Preset.COMPATIBILITY : Box64Preset.INTERMEDIATE;
                fexPreset = hw.ramTier == RamTier.LOW ? FEXCorePreset.COMPATIBILITY : FEXCorePreset.INTERMEDIATE;
                startupSelection = hw.ramTier == RamTier.LOW
                        ? Container.STARTUP_SELECTION_AGGRESSIVE
                        : Container.STARTUP_SELECTION_ESSENTIAL;
                syncCpuTopology = hw.hasBigLittleTopology();
                cpuListWoW64 = cpuList;
                break;
        }

        String graphicsConfig = buildGraphicsDriverConfig(
                driverVersion, maxDeviceMemMb, presentMode, syncFrame, disablePresentWait,
                bcnEmulation, bcnType, bcnCache
        );
        String dxConfig = buildDxWrapperConfig(
                dxvkVersion, async, asyncCache, vkd3dVersion, vkd3dLevel,
                ddrawWrapper, gpuSpoofName, videoMemMb, strictMath
        );
        String envVars = buildEnvVars(hw, resolvedMode);

        return new ProfileRecommendation(
                resolvedMode,
                screenSize,
                graphicsDriver,
                driverVersion,
                graphicsConfig,
                "Vulkan",
                rendererPresentMode,
                filterMode,
                dxwrapper,
                dxConfig,
                boxPreset,
                fexPreset,
                Container.DEFAULT_AUDIO_DRIVER,
                startupSelection,
                syncCpuTopology,
                true,
                cpuList,
                cpuListWoW64,
                envVars
        );
    }

    static GpuVendor detectGpuVendor(String renderer, String socModel) {
        String gpu = renderer == null ? "" : renderer.toLowerCase(Locale.ROOT);
        String soc = socModel == null ? "" : socModel.toLowerCase(Locale.ROOT);

        if (gpu.contains("adreno") || gpu.contains("turnip") || gpu.contains("freedreno")) {
            return GpuVendor.ADRENO;
        }
        if (gpu.contains("mali") || gpu.contains("immortalis")) {
            return GpuVendor.MALI;
        }
        if (gpu.contains("xclipse") || gpu.contains("amd") || gpu.contains("radeon")) {
            return GpuVendor.XCLIPSE;
        }
        if (gpu.contains("powervr") || gpu.contains("rogue")) {
            return GpuVendor.POWERVR;
        }
        if (gpu.isEmpty()) {
            if (soc.contains("sm") || soc.contains("qcm") || soc.contains("sdm") || soc.contains("qualcomm") || soc.contains("qcom")) {
                return GpuVendor.ADRENO;
            }
            if (soc.contains("mt") || soc.contains("dimensity") || soc.contains("helio") || soc.contains("tensor")) {
                return GpuVendor.MALI;
            }
        }
        return GpuVendor.UNKNOWN;
    }

    static RamTier classifyRam(long totalRamMb) {
        if (totalRamMb <= 0L) return RamTier.MID;
        if (totalRamMb <= 4500L) return RamTier.LOW;
        if (totalRamMb <= 6800L) return RamTier.MID;
        return RamTier.HIGH;
    }

    static int extractAdrenoSeries(String renderer) {
        if (renderer == null) return 0;
        Matcher m = ADRENO_NUMBER.matcher(renderer);
        if (!m.find()) return 0;
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    static int extractMaliSeries(String renderer) {
        if (renderer == null) return 0;
        Matcher m = MALI_NUMBER.matcher(renderer);
        if (!m.find()) return 0;
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    static List<Integer> detectPerformanceCores(int[] maxFreqsKhz) {
        int count = maxFreqsKhz.length;
        int minFreq = Integer.MAX_VALUE;
        int maxFreq = 0;
        int validCount = 0;

        for (int freq : maxFreqsKhz) {
            if (freq > 0) {
                minFreq = Math.min(minFreq, freq);
                maxFreq = Math.max(maxFreq, freq);
                validCount++;
            }
        }

        if (validCount < 2 || maxFreq < minFreq * 1.15) {
            return buildAllCoreIndices(count);
        }

        int threshold = (int) Math.round(minFreq * 1.15);
        List<Integer> perf = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            if (maxFreqsKhz[i] >= threshold) {
                perf.add(i);
            }
        }

        if (perf.isEmpty() || perf.size() == count) {
            return buildAllCoreIndices(count);
        }

        // If fewer than 4 big cores exist on an 8+ core chip (e.g., 1+3+4), include top frequencies up to 4 cores.
        if (count >= 6 && perf.size() < 4) {
            List<Integer> byFreq = buildAllCoreIndices(count);
            byFreq.sort((a, b) -> Integer.compare(maxFreqsKhz[b], maxFreqsKhz[a]));
            List<Integer> expanded = new ArrayList<>(byFreq.subList(0, Math.min(4, count)));
            Collections.sort(expanded);
            return expanded;
        }
        return perf;
    }

    private static List<Integer> buildAllCoreIndices(int count) {
        List<Integer> indices = new ArrayList<>(count);
        for (int i = 0; i < count; i++) indices.add(i);
        return indices;
    }

    private static String chooseScreenSize(HardwareSnapshot hw, ProfileMode mode) {
        boolean highEndGpu = (hw.gpuVendor == GpuVendor.ADRENO && hw.adrenoSeries >= 720)
                || (hw.gpuVendor == GpuVendor.XCLIPSE)
                || (hw.gpuVendor == GpuVendor.MALI && hw.maliSeries >= 715);
        boolean midAdreno = hw.gpuVendor == GpuVendor.ADRENO && (hw.adrenoSeries == 0 || hw.adrenoSeries >= 640);

        switch (mode) {
            case PERFORMANCE:
                if (hw.ramTier == RamTier.LOW) return "854x480";
                if (highEndGpu && hw.ramTier == RamTier.HIGH) return "1280x720";
                return "960x544";
            case COMPATIBILITY:
                return hw.ramTier == RamTier.LOW ? "960x544" : "1280x720";
            case GRAPHICS:
                if (highEndGpu && hw.ramTier == RamTier.HIGH) return "1920x1080";
                if ((highEndGpu || midAdreno) && hw.ramTier == RamTier.HIGH) return "1600x900";
                return "1280x720";
            case AUTO:
            default:
                if (hw.ramTier == RamTier.LOW) return "960x544";
                if (hw.gpuVendor == GpuVendor.ADRENO && hw.adrenoSeries > 0 && hw.adrenoSeries < 640) return "960x544";
                return "1280x720";
        }
    }

    private static String chooseDxvkVersion(HardwareSnapshot hw, ProfileMode mode) {
        if (hw.gpuVendor == GpuVendor.MALI || hw.gpuVendor == GpuVendor.POWERVR || hw.gpuVendor == GpuVendor.UNKNOWN) {
            return "1.10.3";
        }
        if (hw.gpuVendor == GpuVendor.ADRENO && hw.adrenoSeries > 0 && hw.adrenoSeries < 640) {
            return mode == ProfileMode.GRAPHICS ? "2.3.1" : "1.10.3";
        }
        if (mode == ProfileMode.COMPATIBILITY && hw.ramTier == RamTier.LOW) {
            return "1.10.3";
        }
        return "2.3.1";
    }

    private static String chooseDxWrapper(HardwareSnapshot hw, ProfileMode mode) {
        if (hw.gpuVendor == GpuVendor.POWERVR) {
            return (mode == ProfileMode.COMPATIBILITY || !hw.supportsVulkan11Plus()) ? "wined3d" : "dxvk+vkd3d";
        }
        if (hw.gpuVendor == GpuVendor.UNKNOWN && !hw.supportsVulkan11Plus()) {
            return "wined3d";
        }
        return "dxvk+vkd3d";
    }

    private static String chooseVkd3dVersion(HardwareSnapshot hw, ProfileMode mode) {
        if (mode == ProfileMode.COMPATIBILITY) return "None";
        return DefaultVersion.VKD3D;
    }

    private static String chooseVideoMemoryMb(HardwareSnapshot hw, ProfileMode mode) {
        if (hw.ramTier == RamTier.LOW) return "1024";
        if (hw.ramTier == RamTier.MID) return mode == ProfileMode.GRAPHICS ? "2048" : "2048";
        return mode == ProfileMode.PERFORMANCE ? "2048" : "4096";
    }

    private static String chooseMaxDeviceMemoryMb(HardwareSnapshot hw, ProfileMode mode) {
        if (hw.ramTier == RamTier.LOW) return "1024";
        if (hw.ramTier == RamTier.MID) return mode == ProfileMode.PERFORMANCE ? "1536" : "2048";
        return "0";
    }

    private static String chooseGpuSpoofName(HardwareSnapshot hw) {
        if (hw.ramTier == RamTier.HIGH && (hw.gpuVendor == GpuVendor.ADRENO || hw.gpuVendor == GpuVendor.XCLIPSE)) {
            return "NVIDIA GeForce GTX 1060";
        }
        return "NVIDIA GeForce GTX 480";
    }

    private static String buildGraphicsDriverConfig(
            String driverVersion,
            String maxDeviceMemory,
            String presentMode,
            boolean syncFrame,
            boolean disablePresentWait,
            String bcnEmulation,
            String bcnType,
            String bcnCache
    ) {
        return "vulkanVersion=1.3"
                + ";version=" + driverVersion
                + ";blacklistedExtensions="
                + ";maxDeviceMemory=" + maxDeviceMemory
                + ";presentMode=" + presentMode
                + ";syncFrame=" + (syncFrame ? "1" : "0")
                + ";disablePresentWait=" + (disablePresentWait ? "1" : "0")
                + ";resourceType=auto"
                + ";bcnEmulation=" + bcnEmulation
                + ";bcnEmulationType=" + bcnType
                + ";bcnEmulationCache=" + bcnCache
                + ";gpuName=Device";
    }

    private static String buildDxWrapperConfig(
            String dxvkVersion,
            String async,
            String asyncCache,
            String vkd3dVersion,
            String vkd3dLevel,
            String ddrawWrapper,
            String gpuName,
            String videoMemMb,
            String strictShaderMath
    ) {
        return "version=" + dxvkVersion
                + ",framerate=0"
                + ",async=" + async
                + ",asyncCache=" + asyncCache
                + ",vkd3dVersion=" + vkd3dVersion
                + ",vkd3dLevel=" + vkd3dLevel
                + ",ddrawrapper=" + ddrawWrapper
                + ",csmt=3"
                + ",gpuName=" + gpuName
                + ",videoMemorySize=" + videoMemMb
                + ",strict_shader_math=" + strictShaderMath
                + ",OffscreenRenderingMode=fbo"
                + ",renderer=gl";
    }

    private static String buildEnvVars(HardwareSnapshot hw, ProfileMode mode) {
        String cacheSize;
        if (hw.ramTier == RamTier.LOW) cacheSize = "256MB";
        else if (hw.ramTier == RamTier.HIGH && mode == ProfileMode.GRAPHICS) cacheSize = "1024MB";
        else cacheSize = "512MB";

        EnvVars env = new EnvVars();
        env.put("WRAPPER_MAX_IMAGE_COUNT", "0");
        env.put("ZINK_DESCRIPTORS", "lazy");
        env.put("ZINK_DEBUG", "compact");
        env.put("MESA_SHADER_CACHE_DISABLE", "false");
        env.put("MESA_SHADER_CACHE_MAX_SIZE", cacheSize);
        env.put("mesa_glthread", "true");
        env.put("WINEESYNC", "1");
        env.put("DXVK_STATE_CACHE", "1");
        env.put("VKD3D_SHADER_MODEL", "6_6");

        if (hw.gpuVendor == GpuVendor.ADRENO) {
            env.put("FD_MESA_DEBUG", "hiprio,sysmem");
        }
        if (mode == ProfileMode.PERFORMANCE) {
            env.put("vblank_mode", "0");
        }
        return env.toString();
    }

    private static String buildSocString() {
        StringBuilder sb = new StringBuilder();
        if (Build.VERSION.SDK_INT >= 31 && Build.SOC_MODEL != null) {
            sb.append(Build.SOC_MODEL).append(' ');
        }
        if (Build.HARDWARE != null) sb.append(Build.HARDWARE).append(' ');
        if (Build.BOARD != null) sb.append(Build.BOARD);
        return sb.toString().trim();
    }

    private static long readTotalRamMb(Context context) {
        if (context != null) {
            try {
                ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                    am.getMemoryInfo(info);
                    if (info.totalMem > 0L) return info.totalMem / (1024L * 1024L);
                }
            } catch (Throwable ignored) {}
        }
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("MemTotal:")) {
                    String num = line.replaceAll("[^0-9]", "");
                    if (!num.isEmpty()) return Long.parseLong(num) / 1024L;
                }
            }
        } catch (Throwable ignored) {}
        return 0L;
    }

    private static int[] readCpuMaxFreqsKhz(int coreCount) {
        int[] freqs = new int[coreCount];
        for (int i = 0; i < coreCount; i++) {
            int maxFreq = FileUtils.readInt("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
            freqs[i] = Math.max(0, maxFreq);
        }
        return freqs;
    }

    private static String joinInts(List<Integer> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(values.get(i));
        }
        return sb.toString();
    }
}
