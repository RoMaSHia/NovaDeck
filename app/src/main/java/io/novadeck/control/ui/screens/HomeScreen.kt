package io.novadeck.control.ui.screens

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.novadeck.control.R
import io.novadeck.control.core.DeviceOptimizerEngine
import io.novadeck.control.core.FindingSeverity
import io.novadeck.control.core.FullDeviceDiagnosis
import io.novadeck.control.core.OptimizerAction
import io.novadeck.control.core.PerformanceTierController
import io.novadeck.control.core.SystemToggleController
import io.novadeck.control.core.TelemetryEngine
import io.novadeck.control.core.TelemetrySwitchTarget
import io.novadeck.control.core.formatBytesCompact
import io.novadeck.control.core.formatSpeedCompact
import io.novadeck.control.ui.components.BrutalistArcGauge
import io.novadeck.control.ui.components.DeckButton
import io.novadeck.control.ui.components.DeckChip
import io.novadeck.control.ui.components.DeckPanel
import io.novadeck.control.ui.components.KeyValueRow
import io.novadeck.control.ui.components.SegmentedBarMeter
import io.novadeck.control.ui.components.TelemetryGuideSheet
import io.novadeck.control.ui.components.ZeroAllocLineChart
import io.novadeck.control.ui.navigation.DeckRoute
import io.novadeck.control.ui.theme.BrutalistColors
import io.novadeck.control.ui.theme.DeckType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ComponentInspect {
    CPU, DISPLAY_GPU, MEMORY, STORAGE, BATTERY, RADIO_SENSORS
}

@Composable
fun HomeScreen(
    telemetry: TelemetryEngine,
    perfController: PerformanceTierController,
    onNavigate: (DeckRoute, Int?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = telemetry.tickVersion.longValue
    val scroll = rememberScrollState()

    var inspectTarget by remember { mutableStateOf<ComponentInspect?>(null) }
    var guideTarget by remember { mutableStateOf<TelemetrySwitchTarget?>(null) }
    var showAllSpecs by remember { mutableStateOf(false) }
    var showAllFindings by remember { mutableStateOf(false) }

    var analyzing by remember { mutableStateOf(false) }
    var optimizing by remember { mutableStateOf(false) }
    var diagnosis by remember { mutableStateOf<FullDeviceDiagnosis?>(null) }
    var optBanner by remember { mutableStateOf<String?>(null) }

    fun runAnalysis() {
        if (analyzing) return
        analyzing = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DeviceOptimizerEngine.runFullDiagnosis(context, telemetry)
            }
            diagnosis = res
            analyzing = false
        }
    }

    fun runOptimizeAll() {
        if (optimizing) return
        optimizing = true
        scope.launch {
            val (res, updatedDiag) = withContext(Dispatchers.IO) {
                val exec = DeviceOptimizerEngine.executeOneTapOptimization(context)
                val diag = DeviceOptimizerEngine.runFullDiagnosis(context, telemetry)
                Pair(exec, diag)
            }
            diagnosis = updatedDiag
            optBanner = context.getString(
                R.string.opt_done_banner,
                res.killedPackagesCount,
                formatBytesCompact(res.ramFreedBytes),
                formatBytesCompact(res.storageFreedBytes)
            )
            optimizing = false
        }
    }

    LaunchedEffect(Unit) {
        runAnalysis()
    }

    val sensorCount = remember {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sm?.getSensorList(Sensor.TYPE_ALL)?.size ?: 0
    }
    val glEsVersion = remember {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        am?.deviceConfigurationInfo?.glEsVersion ?: "3.0"
    }
    val hasVulkan = remember {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)
    }

    val health = telemetry.healthIndex
    val healthColor = when {
        health >= 80 -> BrutalistColors.StatusNominal
        health >= 55 -> BrutalistColors.StatusCaution
        else -> BrutalistColors.StatusFault
    }
    val healthStatusText = when {
        health >= 80 -> stringResource(R.string.status_nominal)
        health >= 55 -> stringResource(R.string.status_elevated)
        else -> stringResource(R.string.status_critical)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Hero Device Card (clean & compact with optional details)
            DeckPanel(
                title = stringResource(R.string.home_tag_identity),
                ledColor = healthColor,
                headerAction = {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(healthColor.copy(alpha = 0.15f))
                            .border(1.dp, healthColor.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "$health% · $healthStatusText",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = healthColor
                        )
                    }
                }
            ) {
                Text(
                    text = telemetry.deviceModel,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = BrutalistColors.BoneInk
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${telemetry.socBoard} · Android ${telemetry.androidVersionLabel} · ${formatUptime(telemetry.uptimeMillis)}",
                    style = DeckType.Body
                )

                if (showAllSpecs) {
                    Spacer(modifier = Modifier.height(10.dp))
                    KeyValueRow(stringResource(R.string.home_arch), "${telemetry.abiString} (${telemetry.coreCount}C)")
                    KeyValueRow(stringResource(R.string.home_kernel), telemetry.kernelVersion)
                    KeyValueRow(stringResource(R.string.home_ram_cap), formatBytesCompact(telemetry.memTotalBytes))
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = if (showAllSpecs) stringResource(R.string.action_hide_details) else stringResource(R.string.action_show_details),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = BrutalistColors.SignalAccent,
                    modifier = Modifier.clickable { showAllSpecs = !showAllSpecs }
                )
            }

            // 2. Smart Optimizer & Advisor (clean, scannable, zero text walls)
            val diag = diagnosis
            val optColor = when {
                diag == null -> BrutalistColors.TitaniumTrace
                diag.optimizationScore >= 85 -> BrutalistColors.StatusNominal
                diag.optimizationScore >= 60 -> BrutalistColors.StatusCaution
                else -> BrutalistColors.StatusFault
            }
            DeckPanel(
                title = stringResource(R.string.opt_tag_advisor),
                ledColor = optColor,
                headerAction = {
                    if (diag != null) {
                        Text(
                            text = "${diag.optimizationScore}%",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = optColor
                        )
                    }
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DeckButton(
                        text = if (optimizing) stringResource(R.string.stor_btn_scanning) else stringResource(R.string.opt_btn_optimize_all),
                        onClick = { runOptimizeAll() },
                        primary = true,
                        enabled = !analyzing && !optimizing,
                        modifier = Modifier.weight(1.35f)
                    )
                    DeckButton(
                        text = if (analyzing) stringResource(R.string.stor_btn_scanning) else stringResource(R.string.opt_btn_analyze),
                        onClick = { runAnalysis() },
                        enabled = !analyzing && !optimizing,
                        modifier = Modifier.weight(0.85f)
                    )
                }

                if (optBanner != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = optBanner ?: "",
                        style = DeckType.DataMono,
                        color = BrutalistColors.StatusNominal
                    )
                }

                if (diag != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MiniStatTag(
                            label = stringResource(R.string.apps_filter_autorun),
                            value = "${diag.runningAutorunCount}/${diag.autorunCount}",
                            onClick = { onNavigate(DeckRoute.APPS, 2) },
                            modifier = Modifier.weight(1f)
                        )
                        MiniStatTag(
                            label = stringResource(R.string.apps_filter_bloat),
                            value = "${diag.bloatOrUnusedCount}",
                            onClick = { onNavigate(DeckRoute.APPS, 3) },
                            modifier = Modifier.weight(1f)
                        )
                        MiniStatTag(
                            label = stringResource(R.string.priv_tab_telemetry),
                            value = "${diag.telemetryFlagsActive}",
                            onClick = { onNavigate(DeckRoute.PRIVACY, 2) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    val visibleFindings = if (showAllFindings) diag.findings else diag.findings.take(3)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (finding in visibleFindings) {
                            val sevColor = when (finding.severity) {
                                FindingSeverity.CRITICAL -> BrutalistColors.StatusFault
                                FindingSeverity.WARN -> BrutalistColors.StatusCaution
                                FindingSeverity.OPTIMAL -> BrutalistColors.StatusNominal
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(BrutalistColors.ObsidianBg)
                                    .border(1.dp, sevColor.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(sevColor)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = finding.title,
                                            style = DeckType.Label,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = finding.whatIsWrong,
                                        style = DeckType.Caption,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (finding.action != OptimizerAction.NONE) {
                                    DeckChip(
                                        text = finding.actionLabel,
                                        selected = true,
                                        accent = sevColor,
                                        onClick = {
                                            when (finding.action) {
                                                OptimizerAction.CLEAN_RAM_CACHE -> runOptimizeAll()
                                                OptimizerAction.OPEN_STORAGE_OPT -> onNavigate(DeckRoute.STORAGE, 3)
                                                OptimizerAction.OPEN_AUTORUN -> onNavigate(DeckRoute.APPS, 2)
                                                OptimizerAction.OPEN_BLOAT -> onNavigate(DeckRoute.APPS, 3)
                                                OptimizerAction.OPEN_TELEMETRY_AUDIT -> onNavigate(DeckRoute.PRIVACY, 2)
                                                OptimizerAction.OPEN_LOCATION_SCAN_SETTINGS -> {
                                                    if (SystemToggleController.canAutoToggleSwitches(context)) {
                                                        scope.launch {
                                                            withContext(Dispatchers.IO) {
                                                                SystemToggleController.setTelemetryToggle(context, TelemetrySwitchTarget.WIFI_SCAN, false)
                                                                SystemToggleController.setTelemetryToggle(context, TelemetrySwitchTarget.BLE_SCAN, false)
                                                            }
                                                            optBanner = context.getString(R.string.priv_auto_switched_off)
                                                            runAnalysis()
                                                        }
                                                    } else {
                                                        guideTarget = TelemetrySwitchTarget.WIFI_SCAN
                                                    }
                                                }
                                                OptimizerAction.OPEN_BATTERY_MONITOR -> onNavigate(DeckRoute.MONITOR, 4)
                                                OptimizerAction.OPEN_KERNEL_TUNER -> onNavigate(DeckRoute.TUNER, 0)
                                                OptimizerAction.NONE -> Unit
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (diag.findings.size > 3) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = if (showAllFindings) {
                                stringResource(R.string.action_hide_details)
                            } else {
                                stringResource(R.string.opt_show_more, diag.findings.size - 3)
                            },
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = BrutalistColors.SignalAccent,
                            modifier = Modifier.clickable { showAllFindings = !showAllFindings }
                        )
                    }
                }
            }

            // 3. Live Vitals
            DeckPanel(
                title = stringResource(R.string.home_tag_telemetry),
                ledColor = BrutalistColors.SignalAccent
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    BrutalistArcGauge(
                        percent = telemetry.totalCpuPct,
                        valueText = "${telemetry.totalCpuPct.toInt()}%",
                        label = stringResource(R.string.home_cpu_load),
                        accentColor = BrutalistColors.SignalAccent,
                        modifier = Modifier.clickable { onNavigate(DeckRoute.MONITOR, 0) }
                    )
                    BrutalistArcGauge(
                        percent = telemetry.ramUsedPct,
                        valueText = "${telemetry.ramUsedPct.toInt()}%",
                        label = stringResource(R.string.home_ram_load),
                        accentColor = BrutalistColors.TitaniumTrace,
                        modifier = Modifier.clickable { onNavigate(DeckRoute.MONITOR, 2) }
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MiniVitalTile(
                        label = stringResource(R.string.home_battery),
                        primary = "${telemetry.batteryPct}%",
                        secondary = String.format("%.1f°C · %d mA", telemetry.batteryTempC, telemetry.batteryCurrentMa),
                        fraction = telemetry.batteryPct / 100f,
                        accent = if (telemetry.batteryPct <= 20) BrutalistColors.StatusFault else BrutalistColors.StatusNominal,
                        onClick = { onNavigate(DeckRoute.MONITOR, 4) },
                        modifier = Modifier.weight(1f)
                    )
                    MiniVitalTile(
                        label = stringResource(R.string.home_storage),
                        primary = "${telemetry.storageUsedPct.toInt()}%",
                        secondary = "${formatBytesCompact(telemetry.storageFreeBytes)} свободно",
                        fraction = telemetry.storageUsedPct / 100f,
                        accent = if (telemetry.storageUsedPct > 90f) BrutalistColors.StatusCaution else BrutalistColors.TitaniumTrace,
                        onClick = { onNavigate(DeckRoute.STORAGE, 0) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MiniVitalTile(
                        label = stringResource(R.string.home_display_hz),
                        primary = "${telemetry.displayRefreshHz.toInt()} Гц",
                        secondary = telemetry.displayResolution,
                        fraction = (telemetry.displayRefreshHz / 120f).coerceIn(0.25f, 1f),
                        accent = BrutalistColors.TitaniumTrace,
                        onClick = { onNavigate(DeckRoute.MONITOR, 1) },
                        modifier = Modifier.weight(1f)
                    )
                    MiniVitalTile(
                        label = stringResource(R.string.home_network),
                        primary = telemetry.netTransport,
                        secondary = "↓${formatSpeedCompact(telemetry.netRxBytesPerSec)} ↑${formatSpeedCompact(telemetry.netTxBytesPerSec)}",
                        fraction = ((telemetry.netRxBytesPerSec + telemetry.netTxBytesPerSec) / (2f * 1024f * 1024f)).coerceIn(0.05f, 1f),
                        accent = if (telemetry.netTransport == "OFFLINE") BrutalistColors.GraphiteFaint else BrutalistColors.StatusNominal,
                        onClick = { onNavigate(DeckRoute.MONITOR, 3) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                ZeroAllocLineChart(
                    primaryBuffer = telemetry.cpuHistory,
                    secondaryBuffer = telemetry.ramHistory,
                    tickVersion = tick,
                    fixedMax = 100f,
                    height = 76.dp,
                    isUltraLite = perfController.isUltraLite
                )
            }

            // 4. Unified Quick Access Grid (clean 2x2 cards instead of redundant lists)
            DeckPanel(
                title = stringResource(R.string.home_tag_components),
                ledColor = BrutalistColors.TitaniumTrace
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ComponentTile(
                            tag = stringResource(R.string.home_rev_tuner),
                            summary = stringResource(R.string.home_mod_tuner_desc),
                            onClick = { onNavigate(DeckRoute.TUNER, 0) },
                            modifier = Modifier.weight(1f)
                        )
                        ComponentTile(
                            tag = stringResource(R.string.nav_hardware),
                            summary = "$sensorCount датчиков · экран · звук",
                            onClick = { onNavigate(DeckRoute.HARDWARE, 0) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ComponentTile(
                            tag = "CPU · ${telemetry.coreCount} ядер",
                            summary = "${telemetry.coreMaxMhz.maxOrNull() ?: 0} МГц · ${String.format("%.1f°C", telemetry.cpuTempC)}",
                            onClick = { inspectTarget = ComponentInspect.CPU },
                            modifier = Modifier.weight(1f)
                        )
                        ComponentTile(
                            tag = stringResource(R.string.nav_bench),
                            summary = stringResource(R.string.home_mod_bench_desc),
                            onClick = { onNavigate(DeckRoute.BENCHMARK, 0) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        val target = inspectTarget
        if (target != null) {
            ComponentInspectorSheet(
                target = target,
                telemetry = telemetry,
                glEsVersion = glEsVersion,
                hasVulkan = hasVulkan,
                sensorCount = sensorCount,
                onDismiss = { inspectTarget = null },
                onOpenMonitor = { tab -> inspectTarget = null; onNavigate(DeckRoute.MONITOR, tab) },
                onOpenStorage = { inspectTarget = null; onNavigate(DeckRoute.STORAGE, 0) },
                onOpenSensors = { inspectTarget = null; onNavigate(DeckRoute.HARDWARE, 0) }
            )
        }

        val activeGuide = guideTarget
        if (activeGuide != null) {
            TelemetryGuideSheet(
                target = activeGuide,
                onAutoUnlockedAndApplied = {
                    SystemToggleController.setTelemetryToggle(context, TelemetrySwitchTarget.BLE_SCAN, false)
                    guideTarget = null
                    optBanner = context.getString(R.string.priv_auto_switched_off)
                    runAnalysis()
                },
                onDismiss = { guideTarget = null }
            )
        }
    }
}

@Composable
private fun MiniStatTag(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(BrutalistColors.SteelElevated)
            .border(1.dp, BrutalistColors.HairlineBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = BrutalistColors.SignalAccent, maxLines = 1)
        Spacer(modifier = Modifier.height(2.dp))
        Text(text = label, style = DeckType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ComponentInspectorSheet(
    target: ComponentInspect,
    telemetry: TelemetryEngine,
    glEsVersion: String,
    hasVulkan: Boolean,
    sensorCount: Int,
    onDismiss: () -> Unit,
    onOpenMonitor: (Int) -> Unit,
    onOpenStorage: () -> Unit,
    onOpenSensors: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BrutalistColors.ObsidianBg.copy(alpha = 0.86f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        DeckPanel(
            title = target.name,
            ledColor = BrutalistColors.SignalAccent,
            borderColor = BrutalistColors.ActiveBorder,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            headerAction = {
                DeckChip(text = stringResource(R.string.action_close), selected = false, onClick = onDismiss)
            }
        ) {
            when (target) {
                ComponentInspect.CPU -> {
                    KeyValueRow("SoC", telemetry.socBoard)
                    KeyValueRow("ABI", telemetry.abiString)
                    KeyValueRow("Cores", "${telemetry.coreCount}")
                    KeyValueRow("Max Clock", "${telemetry.coreMaxMhz.maxOrNull() ?: 0} MHz")
                    KeyValueRow("Load Avg", String.format("%.2f / %.2f / %.2f", telemetry.load1m, telemetry.load5m, telemetry.load15m))
                    KeyValueRow("Temp", String.format("%.1f °C", telemetry.cpuTempC))
                    Spacer(modifier = Modifier.height(12.dp))
                    DeckButton(stringResource(R.string.nav_monitor), onClick = { onOpenMonitor(0) }, primary = true, modifier = Modifier.fillMaxWidth())
                }
                ComponentInspect.DISPLAY_GPU -> {
                    KeyValueRow("Resolution", telemetry.displayResolution)
                    KeyValueRow("Density", "${telemetry.displayDpi} DPI")
                    KeyValueRow("Refresh Rate", "${telemetry.displayRefreshHz.toInt()} Hz")
                    KeyValueRow("OpenGL ES", glEsVersion)
                    KeyValueRow("Vulkan", if (hasVulkan) "Yes" else "No")
                    Spacer(modifier = Modifier.height(12.dp))
                    DeckButton(stringResource(R.string.nav_monitor), onClick = { onOpenMonitor(1) }, primary = true, modifier = Modifier.fillMaxWidth())
                }
                ComponentInspect.MEMORY -> {
                    KeyValueRow("Total RAM", formatBytesCompact(telemetry.memTotalBytes))
                    KeyValueRow("Used", formatBytesCompact(telemetry.memUsedBytes))
                    KeyValueRow("Available", formatBytesCompact(telemetry.memAvailBytes))
                    KeyValueRow("ZRAM / Swap", "${formatBytesCompact(telemetry.memSwapUsedBytes)} / ${formatBytesCompact(telemetry.memSwapTotalBytes)}")
                    Spacer(modifier = Modifier.height(12.dp))
                    DeckButton(stringResource(R.string.nav_monitor), onClick = { onOpenMonitor(2) }, primary = true, modifier = Modifier.fillMaxWidth())
                }
                ComponentInspect.STORAGE -> {
                    KeyValueRow("Capacity", formatBytesCompact(telemetry.storageTotalBytes))
                    KeyValueRow("Free", formatBytesCompact(telemetry.storageFreeBytes))
                    KeyValueRow("Used", "${telemetry.storageUsedPct.toInt()}%")
                    Spacer(modifier = Modifier.height(12.dp))
                    DeckButton(stringResource(R.string.nav_storage), onClick = onOpenStorage, primary = true, modifier = Modifier.fillMaxWidth())
                }
                ComponentInspect.BATTERY -> {
                    KeyValueRow("Level", "${telemetry.batteryPct}%")
                    KeyValueRow("Current", "${telemetry.batteryCurrentMa} mA")
                    KeyValueRow("Voltage", "${telemetry.batteryVoltageMv} mV")
                    KeyValueRow("Temp", String.format("%.1f °C", telemetry.batteryTempC))
                    Spacer(modifier = Modifier.height(12.dp))
                    DeckButton(stringResource(R.string.nav_monitor), onClick = { onOpenMonitor(4) }, primary = true, modifier = Modifier.fillMaxWidth())
                }
                ComponentInspect.RADIO_SENSORS -> {
                    KeyValueRow("Network", telemetry.netTransport)
                    KeyValueRow("IP", telemetry.netLocalIp)
                    KeyValueRow("Sensors", "$sensorCount")
                    Spacer(modifier = Modifier.height(12.dp))
                    DeckButton(stringResource(R.string.nav_hardware), onClick = onOpenSensors, primary = true, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun MiniVitalTile(
    label: String,
    primary: String,
    secondary: String,
    fraction: Float,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(BrutalistColors.ObsidianBg)
            .border(1.dp, BrutalistColors.HairlineBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Text(text = label, style = DeckType.Caption)
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = primary, style = DeckType.MetricMono, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(modifier = Modifier.height(2.dp))
        Text(text = secondary, style = DeckType.Caption, color = BrutalistColors.BoneInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(modifier = Modifier.height(8.dp))
        SegmentedBarMeter(fraction = fraction, height = 6.dp, activeColor = accent)
    }
}

@Composable
private fun ComponentTile(
    tag: String,
    summary: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(BrutalistColors.SteelElevated.copy(alpha = 0.7f))
            .border(1.dp, BrutalistColors.HairlineBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = tag,
                style = DeckType.Label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(text = "→", fontSize = 14.sp, color = BrutalistColors.SignalAccent)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = summary, style = DeckType.Caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private fun formatUptime(ms: Long): String {
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    return "${h}h ${m}m"
}
