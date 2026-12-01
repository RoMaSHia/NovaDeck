package io.novadeck.control.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.novadeck.control.R
import io.novadeck.control.core.AccessTier
import io.novadeck.control.core.CpuClusterPolicy
import io.novadeck.control.core.FindingSeverity
import io.novadeck.control.core.KernelTopologySnapshot
import io.novadeck.control.core.KernelTunerEngine
import io.novadeck.control.core.SystemToggleController
import io.novadeck.control.core.TelemetryEngine
import io.novadeck.control.core.TunerExecutionReport
import io.novadeck.control.core.TunerPreset
import io.novadeck.control.core.formatBytesCompact
import io.novadeck.control.ui.components.DeckButton
import io.novadeck.control.ui.components.DeckChip
import io.novadeck.control.ui.components.DeckPanel
import io.novadeck.control.ui.components.KeyValueRow
import io.novadeck.control.ui.components.SegmentedBarMeter
import io.novadeck.control.ui.theme.BrutalistColors
import io.novadeck.control.ui.theme.DeckType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun KernelTunerScreen(
    telemetry: TelemetryEngine,
    requestedTab: Int = 0,
    requestNonce: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(
        initialPage = requestedTab.coerceIn(0, 3),
        pageCount = { 4 }
    )

    var scanning by remember { mutableStateOf(false) }
    var busyAction by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf<KernelTopologySnapshot?>(null) }
    var lastReport by remember { mutableStateOf<TunerExecutionReport?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    var editSwappiness by remember { mutableIntStateOf(60) }
    var editVfsPressure by remember { mutableIntStateOf(100) }
    var editPageCluster by remember { mutableIntStateOf(0) }
    var editWatermark by remember { mutableIntStateOf(110) }
    var editIoDevice by remember { mutableStateOf("sda") }
    var editIoSched by remember { mutableStateOf("mq-deadline") }
    var editReadAhead by remember { mutableIntStateOf(128) }
    var editDisableIoStats by remember { mutableStateOf(true) }
    var editAnimScale by remember { mutableFloatStateOf(0.5f) }

    val clusterGovMap = remember { mutableStateMapOf<String, String>() }
    val clusterCapPctMap = remember { mutableStateMapOf<String, Int>() }

    var scriptPreset by remember { mutableStateOf(TunerPreset.MAX_FPS_GAMING) }

    fun syncEditorsFromSnapshot(snap: KernelTopologySnapshot) {
        editSwappiness = snap.vm.swappiness
        editVfsPressure = snap.vm.vfsCachePressure
        editPageCluster = snap.vm.pageCluster
        editWatermark = snap.vm.watermarkScaleFactor
        val firstIo = snap.ioQueues.firstOrNull()
        if (firstIo != null) {
            editIoDevice = firstIo.deviceName
            editIoSched = firstIo.activeScheduler
            editReadAhead = firstIo.readAheadKb
            editDisableIoStats = firstIo.ioStats == 0
        }
        editAnimScale = snap.sysFlags.windowAnimScale
        for (cl in snap.clusters) {
            clusterGovMap[cl.policyId] = cl.governor
            val pct = if (cl.hwMaxFreqKhz > 0 && cl.maxFreqKhz > 0) {
                ((cl.maxFreqKhz * 100L) / cl.hwMaxFreqKhz).toInt().coerceIn(50, 100)
            } else 100
            clusterCapPctMap[cl.policyId] = pct
        }
    }

    fun triggerHardwareScan(elevateRoot: Boolean = false) {
        if (scanning) return
        scanning = true
        scope.launch {
            val snap = withContext(Dispatchers.IO) {
                if (elevateRoot) {
                    KernelTunerEngine.tryElevateAndSelfGrant(context)
                }
                val s = KernelTunerEngine.scanTopologyAndBottlenecks(context)
                KernelTunerEngine.ensureStockSnapshotSaved(context, s)
                s
            }
            snapshot = snap
            syncEditorsFromSnapshot(snap)
            scanning = false
        }
    }

    fun connectShizuku() {
        SystemToggleController.requestShizukuPermissionAndUnlock(context) { ok ->
            if (ok) {
                statusBanner = context.getString(R.string.priv_auto_ready_desc)
            }
            triggerHardwareScan(elevateRoot = false)
        }
    }

    fun runPreset(preset: TunerPreset) {
        val snap = snapshot ?: return
        if (busyAction) return
        busyAction = true
        scope.launch {
            val (rep, refreshed) = withContext(Dispatchers.IO) {
                val r = KernelTunerEngine.applyPreset(context, preset, snap)
                val s = KernelTunerEngine.scanTopologyAndBottlenecks(context)
                Pair(r, s)
            }
            lastReport = rep
            snapshot = refreshed
            syncEditorsFromSnapshot(refreshed)
            statusBanner = rep.summaryMessage
            busyAction = false
        }
    }

    fun runRollback() {
        val snap = snapshot ?: return
        if (busyAction) return
        busyAction = true
        scope.launch {
            val (rep, refreshed) = withContext(Dispatchers.IO) {
                val r = KernelTunerEngine.restoreStockValues(context, snap)
                val s = KernelTunerEngine.scanTopologyAndBottlenecks(context)
                Pair(r, s)
            }
            lastReport = rep
            snapshot = refreshed
            syncEditorsFromSnapshot(refreshed)
            statusBanner = rep.summaryMessage
            busyAction = false
        }
    }

    LaunchedEffect(requestNonce) {
        if (requestNonce > 0) {
            val target = requestedTab.coerceIn(0, 3)
            if (pagerState.currentPage != target) {
                pagerState.animateScrollToPage(target)
            }
        }
    }

    LaunchedEffect(Unit) {
        triggerHardwareScan(elevateRoot = false)
    }

    val tabLabels = listOf(
        stringResource(R.string.tuner_tab_radar),
        stringResource(R.string.tuner_tab_cpugpu),
        stringResource(R.string.tuner_tab_vmio),
        stringResource(R.string.tuner_tab_adb)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            tabLabels.forEachIndexed { idx, title ->
                DeckChip(
                    text = title,
                    selected = pagerState.currentPage == idx,
                    onClick = { scope.launch { pagerState.animateScrollToPage(idx) } }
                )
            }
        }

        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 0,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { page ->
            val snap = snapshot
            if (snap == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.stor_btn_scanning),
                        style = DeckType.DataMono,
                        color = BrutalistColors.SignalAccent
                    )
                }
            } else {
                when (page) {
                    0 -> RadarAndPresetsPage(
                        snap = snap,
                        scanning = scanning,
                        busyAction = busyAction,
                        statusBanner = statusBanner,
                        onRescan = { triggerHardwareScan(elevateRoot = false) },
                        onElevate = {
                            if (SystemToggleController.isShizukuRunning() && !SystemToggleController.hasShizukuPermission()) {
                                connectShizuku()
                            } else {
                                triggerHardwareScan(elevateRoot = true)
                            }
                        },
                        onApplyPreset = { runPreset(it) },
                        onRollback = { runRollback() },
                        onOpenAdbTab = { scope.launch { pagerState.animateScrollToPage(3) } }
                    )
                    1 -> CpuAndGpuPage(
                        snap = snap,
                        busyAction = busyAction,
                        clusterGovMap = clusterGovMap,
                        clusterCapPctMap = clusterCapPctMap,
                        onApplyCluster = { cl, gov, capPct ->
                            if (busyAction) return@CpuAndGpuPage
                            busyAction = true
                            scope.launch {
                                val maxK = ((cl.hwMaxFreqKhz * capPct.toLong()) / 100L).toInt()
                                    .coerceIn(cl.hwMinFreqKhz.coerceAtLeast(1), cl.hwMaxFreqKhz.coerceAtLeast(1))
                                val (rep, refreshed) = withContext(Dispatchers.IO) {
                                    val r = KernelTunerEngine.applyClusterConfig(
                                        context = context,
                                        snapshot = snap,
                                        policyId = cl.policyId,
                                        governor = gov,
                                        minFreqKhz = cl.hwMinFreqKhz,
                                        maxFreqKhz = maxK
                                    )
                                    val s = KernelTunerEngine.scanTopologyAndBottlenecks(context)
                                    Pair(r, s)
                                }
                                lastReport = rep
                                snapshot = refreshed
                                statusBanner = rep.summaryMessage
                                busyAction = false
                            }
                        }
                    )
                    2 -> VmZramAndIoPage(
                        snap = snap,
                        busyAction = busyAction,
                        swappiness = editSwappiness,
                        onSwappinessChange = { editSwappiness = it },
                        vfsPressure = editVfsPressure,
                        onVfsChange = { editVfsPressure = it },
                        pageCluster = editPageCluster,
                        onPageClusterChange = { editPageCluster = it },
                        watermark = editWatermark,
                        onWatermarkChange = { editWatermark = it },
                        ioDevice = editIoDevice,
                        onIoDeviceChange = { dev ->
                            editIoDevice = dev
                            snap.ioQueues.firstOrNull { it.deviceName == dev }?.let {
                                editIoSched = it.activeScheduler
                                editReadAhead = it.readAheadKb
                            }
                        },
                        ioSched = editIoSched,
                        onIoSchedChange = { editIoSched = it },
                        readAheadKb = editReadAhead,
                        onReadAheadChange = { editReadAhead = it },
                        disableIoStats = editDisableIoStats,
                        onDisableIoStatsChange = { editDisableIoStats = it },
                        animScale = editAnimScale,
                        onAnimScaleChange = { editAnimScale = it },
                        onApplyCustom = {
                            if (busyAction) return@VmZramAndIoPage
                            busyAction = true
                            scope.launch {
                                val (rep, refreshed) = withContext(Dispatchers.IO) {
                                    val r = KernelTunerEngine.applyCustomVmAndIoTweaks(
                                        context = context,
                                        snapshot = snap,
                                        swappiness = editSwappiness,
                                        vfsCachePressure = editVfsPressure,
                                        pageCluster = editPageCluster,
                                        watermarkScale = editWatermark,
                                        ioDevice = editIoDevice,
                                        ioScheduler = editIoSched,
                                        readAheadKb = editReadAhead,
                                        disableIoStats = editDisableIoStats,
                                        animScale = editAnimScale
                                    )
                                    val s = KernelTunerEngine.scanTopologyAndBottlenecks(context)
                                    Pair(r, s)
                                }
                                lastReport = rep
                                snapshot = refreshed
                                statusBanner = rep.summaryMessage
                                busyAction = false
                            }
                        },
                        onRollback = { runRollback() }
                    )
                    3 -> AdbAndShizukuPage(
                        snap = snap,
                        busyAction = busyAction,
                        scriptPreset = scriptPreset,
                        onSelectPreset = { scriptPreset = it },
                        statusBanner = statusBanner,
                        onConnectShizuku = { connectShizuku() },
                        onRunArtCompile = {
                            if (busyAction) return@AdbAndShizukuPage
                            busyAction = true
                            scope.launch {
                                val rep = withContext(Dispatchers.IO) {
                                    KernelTunerEngine.runArtSpeedProfileCompile(context, snap)
                                }
                                lastReport = rep
                                statusBanner = rep.summaryMessage
                                busyAction = false
                            }
                        },
                        onCopyScript = { script ->
                            KernelTunerEngine.copyScriptToClipboard(context, script)
                            statusBanner = context.getString(R.string.tuner_adb_copied)
                        },
                        onExportScript = { preset, script ->
                            scope.launch {
                                val path = withContext(Dispatchers.IO) {
                                    KernelTunerEngine.exportScriptToDownloads(context, preset, script)
                                }
                                statusBanner = if (path.isNotEmpty()) {
                                    context.getString(R.string.tuner_adb_exported, path)
                                } else {
                                    "Failed to export"
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun RadarAndPresetsPage(
    snap: KernelTopologySnapshot,
    scanning: Boolean,
    busyAction: Boolean,
    statusBanner: String?,
    onRescan: () -> Unit,
    onElevate: () -> Unit,
    onApplyPreset: (TunerPreset) -> Unit,
    onRollback: () -> Unit,
    onOpenAdbTab: () -> Unit
) {
    var showTechDetails by remember { mutableStateOf(false) }

    val tierColor = when (snap.privilege.activeTier) {
        AccessTier.ROOT_KERNEL -> BrutalistColors.StatusNominal
        AccessTier.ADB_SHIZUKU -> BrutalistColors.SignalAccent
        AccessTier.STANDARD_USER -> BrutalistColors.StatusCaution
    }
    val tierLabel = when (snap.privilege.activeTier) {
        AccessTier.ROOT_KERNEL -> stringResource(R.string.tuner_tier_root)
        AccessTier.ADB_SHIZUKU -> stringResource(R.string.tuner_tier_adb)
        AccessTier.STANDARD_USER -> stringResource(R.string.tuner_tier_user)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Mode Presets FIRST (Immediate, pleasant, 1-tap value!)
        DeckPanel(
            title = stringResource(R.string.tuner_tag_presets),
            ledColor = BrutalistColors.SignalAccent,
            headerAction = {
                Text(
                    text = tierLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = tierColor
                )
            }
        ) {
            val presets = listOf(
                Triple(
                    TunerPreset.MAX_FPS_GAMING,
                    stringResource(R.string.tuner_preset_gaming_title),
                    stringResource(R.string.tuner_preset_gaming_desc)
                ),
                Triple(
                    TunerPreset.ULTRA_SMOOTH_UI,
                    stringResource(R.string.tuner_preset_smooth_title),
                    stringResource(R.string.tuner_preset_smooth_desc)
                ),
                Triple(
                    TunerPreset.COLD_SILICON_BATTERY,
                    stringResource(R.string.tuner_preset_battery_title),
                    stringResource(R.string.tuner_preset_battery_desc)
                )
            )

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((preset, title, desc) in presets) {
                    val isCurrent = snap.activePresetName == preset.name
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(BrutalistColors.ObsidianBg)
                            .border(
                                1.dp,
                                if (isCurrent) BrutalistColors.SignalAccent else BrutalistColors.HairlineBorder,
                                RoundedCornerShape(14.dp)
                            )
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = title,
                                style = DeckType.Label,
                                color = if (isCurrent) BrutalistColors.SignalAccent else BrutalistColors.BoneInk
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = desc,
                                style = DeckType.Caption
                            )
                        }
                        DeckChip(
                            text = if (isCurrent) stringResource(R.string.tuner_btn_active) else stringResource(R.string.tuner_btn_apply),
                            selected = true,
                            onClick = { onApplyPreset(preset) }
                        )
                    }
                }
            }

            if (statusBanner != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = statusBanner,
                    style = DeckType.DataMono,
                    color = BrutalistColors.StatusNominal
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DeckButton(
                    text = stringResource(R.string.tuner_btn_elevate),
                    onClick = onElevate,
                    enabled = !scanning && !busyAction,
                    modifier = Modifier.weight(1f)
                )
                DeckButton(
                    text = stringResource(R.string.tuner_btn_rollback_short),
                    onClick = onRollback,
                    danger = true,
                    enabled = !scanning && !busyAction
                )
            }
        }

        // 2. Bottlenecks (Clean & Scannable)
        DeckPanel(
            title = stringResource(R.string.tuner_tag_bottlenecks),
            ledColor = if (snap.bottlenecks.isEmpty()) BrutalistColors.StatusNominal else BrutalistColors.StatusCaution,
            headerAction = {
                DeckChip(
                    text = "↻",
                    selected = false,
                    onClick = onRescan
                )
            }
        ) {
            if (snap.bottlenecks.isEmpty()) {
                Text(
                    text = stringResource(R.string.tuner_bneck_none),
                    style = DeckType.Body,
                    color = BrutalistColors.StatusNominal
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (b in snap.bottlenecks) {
                        val sevColor = when (b.severity) {
                            FindingSeverity.CRITICAL -> BrutalistColors.StatusFault
                            FindingSeverity.WARN -> BrutalistColors.StatusCaution
                            FindingSeverity.OPTIMAL -> BrutalistColors.StatusNominal
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(BrutalistColors.ObsidianBg)
                                .border(1.dp, sevColor.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = b.title,
                                style = DeckType.Label,
                                color = sevColor
                            )
                            Text(
                                text = b.recommendation,
                                style = DeckType.Body
                            )
                        }
                    }
                }
                if (!snap.privilege.hasRootSu) {
                    Spacer(modifier = Modifier.height(12.dp))
                    DeckButton(
                        text = stringResource(R.string.tuner_btn_open_adb_pack),
                        onClick = onOpenAdbTab,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // 3. System Latency & PSI Radar (clean gauges + collapsible extra details)
        DeckPanel(
            title = stringResource(R.string.tuner_tag_psi),
            ledColor = if (snap.jitter.p95JitterUs < 350.0) BrutalistColors.StatusNominal else BrutalistColors.StatusCaution
        ) {
            KeyValueRow(
                stringResource(R.string.tuner_psi_cpu),
                String.format(Locale.US, "%.1f%%", snap.psi.cpuSome10)
            )
            SegmentedBarMeter(
                fraction = (snap.psi.cpuSome10.toFloat() / 50f).coerceIn(0f, 1f),
                activeColor = BrutalistColors.SignalAccent
            )
            Spacer(modifier = Modifier.height(10.dp))

            KeyValueRow(
                stringResource(R.string.tuner_psi_mem),
                String.format(Locale.US, "%.1f%%", snap.psi.memSome10)
            )
            SegmentedBarMeter(
                fraction = (snap.psi.memSome10.toFloat() / 35f).coerceIn(0f, 1f),
                activeColor = BrutalistColors.StatusNominal
            )
            Spacer(modifier = Modifier.height(10.dp))

            KeyValueRow(
                stringResource(R.string.tuner_psi_io),
                String.format(Locale.US, "%.1f%%", snap.psi.ioSome10)
            )
            SegmentedBarMeter(
                fraction = (snap.psi.ioSome10.toFloat() / 35f).coerceIn(0f, 1f),
                activeColor = BrutalistColors.TitaniumTrace
            )

            if (showTechDetails) {
                Spacer(modifier = Modifier.height(10.dp))
                KeyValueRow(
                    stringResource(R.string.tuner_jitter_lbl),
                    String.format(Locale.US, "P95 %.0f µs · AVG %.0f µs", snap.jitter.p95JitterUs, snap.jitter.avgJitterUs),
                    BrutalistColors.SignalAccent
                )
                KeyValueRow(stringResource(R.string.bench_dram_lat), String.format(Locale.US, "%.1f ns", snap.jitter.dramLatencyNs))
                KeyValueRow(stringResource(R.string.tuner_priv_engine), snap.privilege.rootProviderLabel)
                KeyValueRow(stringResource(R.string.tuner_priv_vault), stringResource(R.string.tuner_priv_vault_fmt, snap.backedUpKeysCount))
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = if (showTechDetails) stringResource(R.string.action_hide_details) else stringResource(R.string.action_show_details),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = BrutalistColors.SignalAccent,
                modifier = Modifier.clickable { showTechDetails = !showTechDetails }
            )
        }
    }
}

@Composable
private fun CpuAndGpuPage(
    snap: KernelTopologySnapshot,
    busyAction: Boolean,
    clusterGovMap: MutableMap<String, String>,
    clusterCapPctMap: MutableMap<String, Int>,
    onApplyCluster: (CpuClusterPolicy, String, Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        for (cl in snap.clusters) {
            val selectedGov = clusterGovMap[cl.policyId] ?: cl.governor
            val selectedCap = clusterCapPctMap[cl.policyId] ?: 100
            val targetMaxMhz = ((cl.hwMaxFreqKhz * selectedCap.toLong()) / 100_000L).toInt()

            DeckPanel(
                title = "${cl.policyId.uppercase(Locale.US)} · ${cl.roleLabel.substringAfter("//").trim()}",
                ledColor = if (cl.isThrottled) BrutalistColors.StatusFault else BrutalistColors.SignalAccent,
                headerAction = {
                    Text(
                        text = "Ядра ${cl.cpus}",
                        style = DeckType.Caption
                    )
                }
            ) {
                KeyValueRow(
                    stringResource(R.string.tuner_cpu_freq_range),
                    "${cl.curFreqKhz / 1000} / ${cl.hwMaxFreqKhz / 1000} МГц",
                    if (cl.isThrottled) BrutalistColors.StatusCaution else BrutalistColors.SignalAccent
                )
                KeyValueRow(stringResource(R.string.tuner_cpu_gov), cl.governor)

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (gov in cl.availableGovernors) {
                        DeckChip(
                            text = gov,
                            selected = selectedGov == gov,
                            onClick = { clusterGovMap[cl.policyId] = gov }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.tuner_cpu_select_cap, selectedCap, targetMaxMhz),
                    style = DeckType.Caption
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (pct in listOf(100, 90, 82, 70)) {
                        DeckChip(
                            text = if (pct == 82) "82% Эко" else "$pct%",
                            selected = selectedCap == pct,
                            onClick = { clusterCapPctMap[cl.policyId] = pct },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                DeckButton(
                    text = stringResource(R.string.tuner_btn_apply_cluster, cl.policyId.uppercase(Locale.US)),
                    onClick = { onApplyCluster(cl, selectedGov, selectedCap) },
                    primary = snap.privilege.hasRootSu,
                    enabled = !busyAction,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        DeckPanel(
            title = stringResource(R.string.tuner_tag_gpu),
            ledColor = BrutalistColors.SignalAccent
        ) {
            KeyValueRow("GPU", snap.gpu.model, BrutalistColors.SignalAccent)
            KeyValueRow(
                "Частота",
                "${snap.gpu.curMhz} МГц (макс. ${snap.gpu.maxMhz} МГц)"
            )
            KeyValueRow("Алгоритм", snap.gpu.governor)
            KeyValueRow(
                "Экран",
                "${snap.sysFlags.currentRefreshHz} / ${snap.sysFlags.maxSupportedRefreshHz} Гц"
            )
        }
    }
}

@Composable
private fun VmZramAndIoPage(
    snap: KernelTopologySnapshot,
    busyAction: Boolean,
    swappiness: Int,
    onSwappinessChange: (Int) -> Unit,
    vfsPressure: Int,
    onVfsChange: (Int) -> Unit,
    pageCluster: Int,
    onPageClusterChange: (Int) -> Unit,
    watermark: Int,
    onWatermarkChange: (Int) -> Unit,
    ioDevice: String,
    onIoDeviceChange: (String) -> Unit,
    ioSched: String,
    onIoSchedChange: (String) -> Unit,
    readAheadKb: Int,
    onReadAheadChange: (Int) -> Unit,
    disableIoStats: Boolean,
    onDisableIoStatsChange: (Boolean) -> Unit,
    animScale: Float,
    onAnimScaleChange: (Float) -> Unit,
    onApplyCustom: () -> Unit,
    onRollback: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        DeckPanel(
            title = stringResource(R.string.tuner_tag_zram),
            ledColor = BrutalistColors.SignalAccent
        ) {
            KeyValueRow("Объём ZRAM", formatBytesCompact(snap.zram.disksizeBytes), BrutalistColors.SignalAccent)
            KeyValueRow("Алгоритм", snap.zram.activeAlgo)
            KeyValueRow(
                "Сжатие данных",
                String.format(Locale.US, "%.2fx (%s → %s)", snap.zram.compressionRatio, formatBytesCompact(snap.zram.origDataBytes), formatBytesCompact(snap.zram.comprDataBytes)),
                BrutalistColors.StatusNominal
            )
        }

        DeckPanel(
            title = stringResource(R.string.tuner_tag_vm),
            ledColor = BrutalistColors.StatusNominal
        ) {
            Text(text = "Агрессивность ZRAM (swappiness: $swappiness)", style = DeckType.Label)
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (v in listOf(20, 40, 60, 80, 100)) {
                    DeckChip(text = "$v", selected = swappiness == v, onClick = { onSwappinessChange(v) }, modifier = Modifier.weight(1f))
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(text = "Блок распаковки ZRAM (page-cluster: $pageCluster)", style = DeckType.Label)
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((v, lbl) in listOf(0 to "4 КБ", 1 to "8 КБ", 2 to "16 КБ", 3 to "32 КБ")) {
                    DeckChip(text = lbl, selected = pageCluster == v, onClick = { onPageClusterChange(v) }, modifier = Modifier.weight(1f))
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(text = "Фоновая очистка памяти (watermark: $watermark)", style = DeckType.Label)
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (v in listOf(10, 60, 110, 125)) {
                    DeckChip(text = "$v", selected = watermark == v, onClick = { onWatermarkChange(v) }, modifier = Modifier.weight(1f))
                }
            }
        }

        val activeQueue = snap.ioQueues.firstOrNull { it.deviceName == ioDevice } ?: snap.ioQueues.firstOrNull()
        DeckPanel(
            title = stringResource(R.string.tuner_tag_io),
            ledColor = BrutalistColors.SignalAccent
        ) {
            Text(text = "Планировщик накопителя ($ioDevice)", style = DeckType.Label)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val scheds = activeQueue?.availableSchedulers ?: listOf("mq-deadline", "kyber", "bfq", "none")
                for (s in scheds) {
                    DeckChip(text = s, selected = ioSched == s, onClick = { onIoSchedChange(s) })
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(text = "Скорость анимаций системы: ${animScale}x", style = DeckType.Label)
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (sc in listOf(0.0f, 0.25f, 0.5f, 1.0f)) {
                    DeckChip(text = "${sc}x", selected = animScale == sc, onClick = { onAnimScaleChange(sc) }, modifier = Modifier.weight(1f))
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeckButton(
                    text = stringResource(R.string.tuner_btn_apply_custom),
                    onClick = onApplyCustom,
                    primary = true,
                    enabled = !busyAction,
                    modifier = Modifier.weight(1f)
                )
                DeckButton(
                    text = stringResource(R.string.tuner_btn_rollback_short),
                    onClick = onRollback,
                    danger = true,
                    enabled = !busyAction
                )
            }
        }
    }
}

@Composable
private fun AdbAndShizukuPage(
    snap: KernelTopologySnapshot,
    busyAction: Boolean,
    scriptPreset: TunerPreset,
    onSelectPreset: (TunerPreset) -> Unit,
    statusBanner: String?,
    onConnectShizuku: () -> Unit,
    onRunArtCompile: () -> Unit,
    onCopyScript: (String) -> Unit,
    onExportScript: (TunerPreset, String) -> Unit
) {
    val context = LocalContext.current
    var showScriptText by remember { mutableStateOf(false) }
    val shizukuAuthorized = SystemToggleController.hasShizukuPermission()
    val generatedScript = remember(scriptPreset, snap) {
        KernelTunerEngine.buildAdbScriptForPreset(context, scriptPreset, snap)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        DeckPanel(
            title = stringResource(R.string.tuner_tag_adb_status),
            ledColor = if (snap.privilege.hasWriteSecureSettings || shizukuAuthorized) BrutalistColors.StatusNominal else BrutalistColors.SignalAccent
        ) {
            KeyValueRow(
                "Shizuku",
                when {
                    shizukuAuthorized -> "Подключён"
                    SystemToggleController.isShizukuRunning() -> "Запущен (нажмите Разрешить)"
                    snap.privilege.isShizukuInstalled -> "Установлен (не запущен)"
                    else -> "Не установлен"
                },
                if (shizukuAuthorized) BrutalistColors.StatusNominal else BrutalistColors.StatusCaution
            )
            KeyValueRow(
                "Прямое управление",
                if (snap.privilege.hasWriteSecureSettings) "Активно" else "Ожидает выдачи",
                if (snap.privilege.hasWriteSecureSettings) BrutalistColors.StatusNominal else BrutalistColors.StatusCaution
            )
            KeyValueRow("Заморозка фона", snap.sysFlags.cachedAppsFreezer)
            KeyValueRow("Анимации", "${snap.sysFlags.windowAnimScale}x")

            Spacer(modifier = Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!shizukuAuthorized) {
                    DeckButton(
                        text = stringResource(R.string.guide_btn_shizuku_allow),
                        primary = true,
                        onClick = onConnectShizuku,
                        modifier = Modifier.weight(1f)
                    )
                }
                DeckButton(
                    text = stringResource(R.string.tuner_btn_art_compile),
                    onClick = onRunArtCompile,
                    primary = shizukuAuthorized || snap.privilege.hasRootSu,
                    enabled = !busyAction,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        DeckPanel(
            title = stringResource(R.string.tuner_tag_adb_gen),
            ledColor = BrutalistColors.SignalAccent
        ) {
            Text(
                text = stringResource(R.string.tuner_adb_gen_desc),
                style = DeckType.Body
            )
            Spacer(modifier = Modifier.height(10.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((p, lbl) in listOf(
                    TunerPreset.MAX_FPS_GAMING to "Игры / FPS",
                    TunerPreset.ULTRA_SMOOTH_UI to "120 Гц",
                    TunerPreset.COLD_SILICON_BATTERY to "Батарея"
                )) {
                    DeckChip(
                        text = lbl,
                        selected = scriptPreset == p,
                        onClick = { onSelectPreset(p) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeckButton(
                    text = stringResource(R.string.tuner_btn_copy_adb),
                    onClick = { onCopyScript(generatedScript) },
                    primary = true,
                    modifier = Modifier.weight(1f)
                )
                DeckButton(
                    text = stringResource(R.string.tuner_btn_export_adb),
                    onClick = { onExportScript(scriptPreset, generatedScript) },
                    modifier = Modifier.weight(1f)
                )
            }

            if (statusBanner != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(text = statusBanner, style = DeckType.DataMono, color = BrutalistColors.StatusNominal)
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = if (showScriptText) stringResource(R.string.action_hide_details) else stringResource(R.string.tuner_show_script_code),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = BrutalistColors.SignalAccent,
                modifier = Modifier.clickable { showScriptText = !showScriptText }
            )

            if (showScriptText) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(BrutalistColors.ObsidianBg)
                        .border(1.dp, BrutalistColors.HairlineBorder, RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = generatedScript,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = BrutalistColors.BoneInk
                    )
                }
            }
        }
    }
}
