package com.winlator.cmod.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.winlator.cmod.R
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.HardwareProfileEngine
import com.winlator.cmod.core.HardwareProfileEngine.HardwareSnapshot
import com.winlator.cmod.core.HardwareProfileEngine.ProfileMode
import com.winlator.cmod.core.HardwareProfileEngine.ProfileRecommendation
import com.winlator.cmod.ui.uiStr

internal fun hardwareProfileLabel(context: Context, mode: ProfileMode): String = when (mode) {
    ProfileMode.AUTO -> context.getString(R.string.ui_hw_profile_auto)
    ProfileMode.PERFORMANCE -> context.getString(R.string.ui_hw_profile_performance)
    ProfileMode.COMPATIBILITY -> context.getString(R.string.ui_hw_profile_compatibility)
    ProfileMode.GRAPHICS -> context.getString(R.string.ui_hw_profile_graphics)
}

internal fun hardwareProfileChoices(context: Context): Map<String, String> = linkedMapOf(
    ProfileMode.AUTO.id to hardwareProfileLabel(context, ProfileMode.AUTO),
    ProfileMode.PERFORMANCE.id to hardwareProfileLabel(context, ProfileMode.PERFORMANCE),
    ProfileMode.COMPATIBILITY.id to hardwareProfileLabel(context, ProfileMode.COMPATIBILITY),
    ProfileMode.GRAPHICS.id to hardwareProfileLabel(context, ProfileMode.GRAPHICS)
)

internal fun resolveRecommendationForCatalog(
    rec: ProfileRecommendation,
    catalog: SettingsCatalog?
): ProfileRecommendation {
    if (catalog == null) return rec

    val installedDrivers = catalog.drivers.filter { it.installed }.map { it.id }
    val resolvedDriver = if (installedDrivers.any { it.equals(rec.driverVersion, ignoreCase = true) }) {
        rec.driverVersion
    } else if (rec.graphicsDriver.equals("freedreno", ignoreCase = true)) {
        installedDrivers.firstOrNull { isTurnipDriver(it) } ?: installedDrivers.firstOrNull() ?: rec.driverVersion
    } else {
        installedDrivers.firstOrNull { it.equals("System", ignoreCase = true) } ?: rec.driverVersion
    }

    val desiredDxvk = readConfig(rec.dxwrapperConfig, "version", ',')
    val resolvedDxvk = if (catalog.dxvk.installed.any { it.equals(desiredDxvk, ignoreCase = true) }) {
        desiredDxvk
    } else {
        catalog.dxvk.installed.firstOrNull() ?: desiredDxvk
    }

    val desiredVkd3d = readConfig(rec.dxwrapperConfig, "vkd3dVersion", ',')
    val resolvedVkd3d = if (desiredVkd3d.equals("None", ignoreCase = true) ||
        catalog.vkd3d.installed.any { it.equals(desiredVkd3d, ignoreCase = true) }
    ) {
        desiredVkd3d
    } else {
        "None"
    }

    val updatedGraphicsConfig = writeConfig(rec.graphicsDriverConfig, "version", resolvedDriver, ';')
    var updatedDxConfig = writeConfig(rec.dxwrapperConfig, "version", resolvedDxvk, ',')
    updatedDxConfig = writeConfig(updatedDxConfig, "vkd3dVersion", resolvedVkd3d, ',')

    return ProfileRecommendation(
        rec.profile,
        rec.screenSize,
        rec.graphicsDriver,
        resolvedDriver,
        updatedGraphicsConfig,
        rec.renderer,
        rec.rendererPresentMode,
        rec.rendererFilterMode,
        rec.dxwrapper,
        updatedDxConfig,
        rec.box64Preset,
        rec.fexcorePreset,
        rec.audioDriver,
        rec.startupSelection,
        rec.syncCpuTopology,
        rec.forceSsbs,
        rec.cpuList,
        rec.cpuListWoW64,
        rec.envVars
    )
}

internal fun applyHardwareProfileToContainer(
    context: Context,
    container: Container,
    mode: ProfileMode,
    catalog: SettingsCatalog? = null
): HardwareSnapshot {
    val snapshot = HardwareProfileEngine.detect(context)
    val rec = resolveRecommendationForCatalog(HardwareProfileEngine.recommend(snapshot, mode), catalog)

    container.setScreenSize(rec.screenSize)
    container.setEnvVars(cleanContainerEnvironment(rec.envVars))
    container.setCPUList(rec.cpuList)
    container.setCPUListWoW64(rec.cpuListWoW64)
    container.setSyncCpuTopology(rec.syncCpuTopology)
    container.setGraphicsDriver(rec.graphicsDriver)
    container.setGraphicsDriverConfig(rec.graphicsDriverConfig)
    container.setRendererNative(false)
    container.setUseDisplayX(false)
    container.setRendererPresentMode(rec.rendererPresentMode)
    container.setRendererFilterMode(rec.rendererFilterMode)
    container.setDXWrapper(rec.dxwrapper)
    container.setDXWrapperConfig(rec.dxwrapperConfig)
    container.setAudioDriver(rec.audioDriver)
    container.setBox64Preset(rec.box64Preset)
    container.setFEXCorePreset(rec.fexcorePreset)
    container.setStartupSelection(rec.startupSelection)
    container.setForceSsbs(rec.forceSsbs)
    container.putExtra(HardwareProfileEngine.EXTRA_HARDWARE_PROFILE, rec.profile.id)
    container.putExtra("openGlDefaultInitialized", "1")
    container.putExtra("autoMesaGlVersionOverride", "0")
    container.saveData()
    return snapshot
}

@Composable
internal fun HardwareProfileCard(
    selectedProfileId: String,
    onSelectProfile: (ProfileMode) -> Unit
) {
    val context = LocalContext.current
    val snapshot = remember { HardwareProfileEngine.detect(context) }
    val choices = remember { hardwareProfileChoices(context) }
    val normalizedId = remember(selectedProfileId) { ProfileMode.fromId(selectedProfileId).id }

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                uiStr(R.string.ui_hw_profile_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "${uiStr(R.string.ui_hw_detected_label)}: ${snapshot.summaryLabel()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp)
            )
        }
        SettingsDivider()
        SettingMappedChoice(
            label = uiStr(R.string.ui_hw_profile_label),
            selectedId = normalizedId,
            entries = choices
        ) { pickedId ->
            onSelectProfile(ProfileMode.fromId(pickedId))
        }
    }
}
