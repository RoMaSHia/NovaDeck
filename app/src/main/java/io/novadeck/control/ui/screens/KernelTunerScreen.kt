package io.novadeck.control.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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

    // Custom VM & I/O editable states
    var editSwappiness by remember { mutableIntStateOf(60) }
    var editVfsPressure by remember { mutableIntStateOf(100) }
    var editPageCluster by remember { mutableIntStateOf(0) }
    var editWatermark by remember { mutableIntStateOf(110) }
    var editIoDevice by remember { mutableStateOf("sda") }
    var editIoSched by remember { mutableStateOf("mq-deadline") }
    var editReadAhead by remember { mutableIntStateOf(128) }
    var editDisableIoStats by remember { mutableStateOf(true) }
    var editAnimScale by remember { mutableFloatStateOf(0.5f) }

    // Per-cluster custom governor & ceiling percentage
    val clusterGovMap = remember { mutableStateMapOf<String, String>() }
    val clusterCapPctMap = remember { mutableStateMapOf<String, Int>() }

    // Selected preset for ADB script generator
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
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                        lastReport = lastReport,
                        statusBanner = statusBanner,
                        onRescan = { triggerHardwareScan(elevateRoot = false) },
                        onElevate = { triggerHardwareScan(elevateRoot = true) },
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
                                    "Failed to export script"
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
    lastReport: TunerExecutionReport?,
    statusBanner: String?,
    onRescan: () -> Unit,
    onElevate: () -> Unit,
    onApplyPreset: (TunerPreset) -> Unit,
    onRollback: () -> Unit,
    onOpenAdbTab: () -> Unit
) {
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
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 01 // PRIVILEGE & ANTI-BRICK GUARD
        DeckPanel(
            title = stringResource(R.string.tuner_tag_privilege),
            ledColor = tierColor,
            headerAction = {
                Text(
                    text = tierLabel,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    color = tierColor
                )
            }
        ) {
            KeyValueRow(stringResource(R.string.tuner_priv_engine), snap.privilege.rootProviderLabel, tierColor)
            KeyValueRow(
                stringResource(R.string.tuner_priv_secure_settings),
                if (snap.privilege.hasWriteSecureSettings) "GRANTED" else "NOT GRANTED (ADB/SHIZUKU)",
                if (snap.privilege.hasWriteSecureSettings) BrutalistColors.StatusNominal else BrutalistColors.StatusCaution
            )
            KeyValueRow(
                stringResource(R.string.tuner_priv_vault),
                stringResource(R.string.tuner_priv_vault_fmt, snap.backedUpKeysCount),
                BrutalistColors.SignalAccent
            )
            KeyValueRow(
                stringResource(R.string.tuner_priv_active_preset),
                snap.activePresetName,
                BrutalistColors.BoneInk
            )

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.tuner_safety_banner),
                style = DeckType.Caption,
                color = BrutalistColors.StatusNominal
            )

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DeckButton(
                    text = if (scanning) stringResource(R.string.stor_btn_scanning) else stringResource(R.string.tuner_btn_rescan),
                    onClick = onRescan,
                    enabled = !scanning && !busyAction,
                    modifier = Modifier.weight(1f)
                )
                DeckButton(
                    text = stringResource(R.string.tuner_btn_elevate),
                    onClick = onElevate,
                    enabled = !scanning && !busyAction,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            DeckButton(
                text = stringResource(R.string.tuner_btn_rollback),
                onClick = onRollback,
                danger = true,
                enabled = !scanning && !busyAction,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // 02 // PSI PRESSURE STALL & SCHEDULER JITTER RADAR
        DeckPanel(
            title = stringResource(R.string.tuner_tag_psi),
            ledColor = if (snap.jitter.p95JitterUs < 350.0) BrutalistColors.StatusNominal else BrutalistColors.StatusCaution,
            headerAction = {
                Text(
                    text = snap.psi.source,
                    style = DeckType.Caption,
                    color = BrutalistColors.SignalAccent
                )
            }
        ) {
            KeyValueRow(
                stringResource(R.string.tuner_psi_cpu),
                String.format(Locale.US, "avg10: %.2f%% · avg60: %.2f%%", snap.psi.cpuSome10, snap.psi.cpuSome60)
            )
            SegmentedBarMeter(
                fraction = (snap.psi.cpuSome10.toFloat() / 50f).coerceIn(0f, 1f),
                activeColor = if (snap.psi.cpuSome10 > 20.0) BrutalistColors.StatusFault else BrutalistColors.SignalAccent
            )
            Spacer(modifier = Modifier.height(6.dp))

            KeyValueRow(
                stringResource(R.string.tuner_psi_mem),
                String.format(Locale.US, "some: %.2f%% · full: %.2f%%", snap.psi.memSome10, snap.psi.memFull10)
            )
            SegmentedBarMeter(
                fraction = (snap.psi.memSome10.toFloat() / 35f).coerceIn(0f, 1f),
                activeColor = if (snap.psi.memFull10 > 2.5) BrutalistColors.StatusFault else BrutalistColors.StatusNominal
            )
            Spacer(modifier = Modifier.height(6.dp))

            KeyValueRow(
                stringResource(R.string.tuner_psi_io),
                String.format(Locale.US, "some: %.2f%% · iowait: %.2f%%", snap.psi.ioSome10, snap.psi.ioWaitPct)
            )
            SegmentedBarMeter(
                fraction = (snap.psi.ioSome10.toFloat() / 35f).coerceIn(0f, 1f),
                activeColor = if (snap.psi.ioSome10 > 10.0) BrutalistColors.StatusCaution else BrutalistColors.TitaniumTrace
            )
            Spacer(modifier = Modifier.height(8.dp))

            KeyValueRow(
                stringResource(R.string.tuner_jitter_lbl),
                String.format(
                    Locale.US,
                    "AVG %.0f µs · P95 %.0f µs · MAX %.0f µs",
                    snap.jitter.avgJitterUs,
                    snap.jitter.p95JitterUs,
                    snap.jitter.maxJitterUs
                ),
                valueColor = BrutalistColors.SignalAccent
            )
            KeyValueRow(
                stringResource(R.string.bench_dram_lat),
                String.format(Locale.US, "%.1f ns", snap.jitter.dramLatencyNs)
            )
        }

        // 03 // 1-TAP ENGINE TUNING PRESETS
        DeckPanel(
            title = stringResource(R.string.tuner_tag_presets),
            ledColor = BrutalistColors.SignalAccent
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

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((preset, title, desc) in presets) {
                    val isCurrent = snap.activePresetName == preset.name
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(BrutalistColors.ObsidianBg, RoundedCornerShape(2.dp))
                            .border(
                                1.dp,
                                if (isCurrent) BrutalistColors.SignalAccent else BrutalistColors.HairlineBorder,
                                RoundedCornerShape(2.dp)
                            )
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = title,
                                style = DeckType.DataMono,
                                color = if (isCurrent) BrutalistColors.SignalAccent else BrutalistColors.BoneInk,
                                modifier = Modifier.weight(1f)
                            )
                            DeckChip(
                                text = if (isCurrent) stringResource(R.string.tuner_btn_active) else stringResource(R.string.tuner_btn_apply),
                                selected = true,
                                onClick = { onApplyPreset(preset) }
                            )
                        }
                        Text(
                            text = desc,
                            style = DeckType.Caption,
                            color = BrutalistColors.TungstenMute
                        )
                    }
                }
            }

            if (statusBanner != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = statusBanner,
                    style = DeckType.DataMono,
                    color = BrutalistColors.StatusNominal
                )
            }

            if (lastReport != null && lastReport.executionLog.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BrutalistColors.ObsidianBg, RoundedCornerShape(2.dp))
                        .border(1.dp, BrutalistColors.HairlineBorder, RoundedCornerShape(2.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    for (logLine in lastReport.executionLog.take(6)) {
                        Text(
                            text = "» $logLine",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = BrutalistColors.TungstenMute
                        )
                    }
                }
            }
        }

        // 04 // DETECTED HARDWARE & KERNEL BOTTLENECKS
        DeckPanel(
            title = stringResource(R.string.tuner_tag_bottlenecks),
            ledColor = if (snap.bottlenecks.isEmpty()) BrutalistColors.StatusNominal else BrutalistColors.StatusCaution,
            headerAction = {
                Text(
                    text = "${snap.bottlenecks.size}",
                    style = DeckType.DataMono,
                    color = if (snap.bottlenecks.isEmpty()) BrutalistColors.StatusNominal else BrutalistColors.StatusCaution
                )
            }
        ) {
            if (snap.bottlenecks.isEmpty()) {
                Text(
                    text = stringResource(R.string.tuner_bneck_none),
                    style = DeckType.DataMono,
                    color = BrutalistColors.StatusNominal
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (b in snap.bottlenecks) {
                        val sevColor = when (b.severity) {
                            FindingSeverity.CRITICAL -> BrutalistColors.StatusFault
                            FindingSeverity.WARN -> BrutalistColors.StatusCaution
                            FindingSeverity.OPTIMAL -> BrutalistColors.StatusNominal
                        }
                        val reqBadge = when (b.requiredTier) {
                            AccessTier.ROOT_KERNEL -> "ROOT / SYSFS"
                            AccessTier.ADB_SHIZUKU -> "ADB / SHIZUKU"
                            AccessTier.STANDARD_USER -> "USER API"
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(BrutalistColors.ObsidianBg, RoundedCornerShape(2.dp))
                                .border(1.dp, sevColor.copy(alpha = 0.55f), RoundedCornerShape(2.dp))
                                .padding(9.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = b.title,
                                    style = DeckType.DataMono,
                                    color = sevColor,
                                    modifier = Modifier.weight(1f).padding(end = 6.dp)
                                )
                                Text(
                                    text = reqBadge,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 9.5.sp,
                                    color = BrutalistColors.SignalAccent
                                )
                            }
                            Text(
                                text = "${stringResource(R.string.opt_lbl_wrong)} ${b.technicalDetail}",
                                style = DeckType.Caption,
                                color = BrutalistColors.BoneInk
                            )
                            Text(
                                text = "${stringResource(R.string.opt_lbl_do)} ${b.recommendation}",
                                style = DeckType.Caption,
                                color = BrutalistColors.TungstenMute
                            )
                            Text(
                                text = "$ ${b.quickFixCommand}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.5.sp,
                                color = BrutalistColors.SignalAccent
                            )
                        }
                    }
                }
                if (!snap.privilege.hasRootSu) {
                    Spacer(modifier = Modifier.height(8.dp))
                    DeckButton(
                        text = stringResource(R.string.tuner_btn_open_adb_pack),
                        onClick = onOpenAdbTab,
                        primary = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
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
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 01 // CPU CLUSTERS & GOVERNOR / ECO-CAP TUNING
        for (cl in snap.clusters) {
            val selectedGov = clusterGovMap[cl.policyId] ?: cl.governor
            val selectedCap = clusterCapPctMap[cl.policyId] ?: 100
            val targetMaxMhz = ((cl.hwMaxFreqKhz * selectedCap.toLong()) / 100_000L).toInt()

            DeckPanel(
                title = "${cl.policyId.uppercase(Locale.US)} // ${cl.roleLabel}",
                ledColor = if (cl.isThrottled) BrutalistColors.StatusFault else BrutalistColors.SignalAccent,
                headerAction = {
                    Text(
                        text = "CPUs: ${cl.cpus}",
                        style = DeckType.Caption,
                        color = BrutalistColors.BoneInk
                    )
                }
            ) {
                KeyValueRow(
                    stringResource(R.string.tuner_cpu_freq_range),
                    "${cl.curFreqKhz / 1000} MHz (${cl.minFreqKhz / 1000}..${cl.maxFreqKhz / 1000} / HW ${cl.hwMaxFreqKhz / 1000} MHz)",
                    if (cl.isThrottled) BrutalistColors.StatusCaution else BrutalistColors.SignalAccent
                )
                KeyValueRow(stringResource(R.string.tuner_cpu_gov), cl.governor)
                if (cl.upRateLimitUs >= 0 || cl.downRateLimitUs >= 0) {
                    KeyValueRow(
                        stringResource(R.string.tuner_cpu_ratelimits),
                        "UP: ${cl.upRateLimitUs} µs · DOWN: ${cl.downRateLimitUs} µs"
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.tuner_cpu_select_gov),
                    style = DeckType.Caption,
                    color = BrutalistColors.TungstenMute
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    for (gov in cl.availableGovernors) {
                        DeckChip(
                            text = gov,
                            selected = selectedGov == gov,
                            onClick = { clusterGovMap[cl.policyId] = gov }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.tuner_cpu_select_cap, selectedCap, targetMaxMhz),
                    style = DeckType.Caption,
                    color = BrutalistColors.TungstenMute
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    for (pct in listOf(100, 90, 82, 70)) {
                        DeckChip(
                            text = if (pct == 82) "82% ECO" else "$pct%",
                            selected = selectedCap == pct,
                            onClick = { clusterCapPctMap[cl.policyId] = pct },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                DeckButton(
                    text = stringResource(R.string.tuner_btn_apply_cluster, cl.policyId.uppercase(Locale.US)),
                    onClick = { onApplyCluster(cl, selectedGov, selectedCap) },
                    primary = snap.privilege.hasRootSu,
                    enabled = !busyAction,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 02 // GPU & DEVFREQ
        DeckPanel(
            title = stringResource(R.string.tuner_tag_gpu),
            ledColor = BrutalistColors.SignalAccent
        ) {
            KeyValueRow("GPU MODEL", snap.gpu.model, BrutalistColors.SignalAccent)
            KeyValueRow("SYSFS NODE", snap.gpu.nodePath)
            KeyValueRow(
                "CLOCK / BUSY",
                "${snap.gpu.curMhz} MHz (MAX ${snap.gpu.maxMhz} MHz) · ${if (snap.gpu.busyPct >= 0) "${snap.gpu.busyPct}%" else "N/A"}"
            )
            KeyValueRow("GOVERNOR", snap.gpu.governor)
            if (snap.gpu.defaultPwrLevel >= 0) {
                KeyValueRow(
                    "ADRENO PWRLEVEL",
                    "DEFAULT: ${snap.gpu.defaultPwrLevel} (MAX 0 .. MIN ${snap.gpu.minPwrLevel} · THERM ${snap.gpu.thermalPwrLevel})"
                )
            }
            KeyValueRow(
                "DISPLAY REFRESH",
                "${snap.sysFlags.currentRefreshHz} Hz / MAX ${snap.sysFlags.maxSupportedRefreshHz} Hz"
            )
        }

        // 03 // EAS SCHEDULER & THERMAL HEADROOM
        DeckPanel(
            title = stringResource(R.string.tuner_tag_sched_therm),
            ledColor = BrutalistColors.StatusNominal
        ) {
            KeyValueRow("EAS (ENERGY AWARE)", if (snap.sched.easEnabled == 1) "ENABLED (1)" else "DISABLED (0)")
            KeyValueRow("TOP-APP UCLAMP.MIN", "${snap.sched.topAppUclampMin}")
            KeyValueRow("SCHEDTUNE BOOST", "${snap.sched.topAppBoost} · PREFER_IDLE=${snap.sched.preferIdle}")
            KeyValueRow("CPU INPUT BOOST", "${snap.sched.inputBoostMs} ms")

            if (snap.thermalZones.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                for (tz in snap.thermalZones) {
                    KeyValueRow(
                        label = "THERM // ${tz.zoneName}",
                        value = String.format(
                            Locale.US,
                            "%.1f°C (TRIP %.0f°C · -%.1f°C HEADROOM)",
                            tz.tempC,
                            tz.tripPointC,
                            tz.headroomC
                        ),
                        valueColor = if (tz.tempC >= 55.0) BrutalistColors.StatusCaution else BrutalistColors.BoneInk
                    )
                }
            }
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
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 01 // ZRAM COMPRESSION ENGINE
        DeckPanel(
            title = stringResource(R.string.tuner_tag_zram),
            ledColor = BrutalistColors.SignalAccent
        ) {
            KeyValueRow("ZRAM DISKSIZE", formatBytesCompact(snap.zram.disksizeBytes), BrutalistColors.SignalAccent)
            KeyValueRow("ACTIVE ALGORITHM", "${snap.zram.activeAlgo} (${snap.zram.availableAlgos.joinToString(" ")})")
            KeyValueRow(
                "ORIGINAL / COMPRESSED",
                "${formatBytesCompact(snap.zram.origDataBytes)} → ${formatBytesCompact(snap.zram.comprDataBytes)}"
            )
            KeyValueRow(
                "COMPRESSION RATIO",
                String.format(Locale.US, "%.2fx (RAM USED: %s)", snap.zram.compressionRatio, formatBytesCompact(snap.zram.memUsedBytes)),
                BrutalistColors.StatusNominal
            )
        }

        // 02 // VIRTUAL MEMORY (/proc/sys/vm) TUNER
        DeckPanel(
            title = stringResource(R.string.tuner_tag_vm),
            ledColor = BrutalistColors.StatusNominal
        ) {
            Text(
                text = "vm.swappiness = $swappiness (Stock: ${snap.vm.swappiness})",
                style = DeckType.DataMono,
                color = BrutalistColors.BoneInk
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                for (v in listOf(20, 40, 60, 80, 100, 140)) {
                    DeckChip(
                        text = "$v",
                        selected = swappiness == v,
                        onClick = { onSwappinessChange(v) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "vm.page-cluster = $pageCluster (${1 shl pageCluster} pages = ${(1 shl pageCluster) * 4} KB/fault)",
                style = DeckType.DataMono,
                color = BrutalistColors.BoneInk
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                for ((v, lbl) in listOf(0 to "0 (4KB ZRAM)", 1 to "1 (8KB)", 2 to "2 (16KB)", 3 to "3 (32KB)")) {
                    DeckChip(
                        text = lbl,
                        selected = pageCluster == v,
                        onClick = { onPageClusterChange(v) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "vm.watermark_scale_factor = $watermark (kswapd early reclaim)",
                style = DeckType.DataMono,
                color = BrutalistColors.BoneInk
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                for (v in listOf(10, 50, 90, 110, 125, 180)) {
                    DeckChip(
                        text = "$v",
                        selected = watermark == v,
                        onClick = { onWatermarkChange(v) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "vm.vfs_cache_pressure = $vfsPressure (inode/dentry cache retention)",
                style = DeckType.DataMono,
                color = BrutalistColors.BoneInk
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                for (v in listOf(50, 80, 100, 120, 160)) {
                    DeckChip(
                        text = "$v",
                        selected = vfsPressure == v,
                        onClick = { onVfsChange(v) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 03 // BLOCK I/O QUEUE & FRAME ANIMATION TUNER
        val activeQueue = snap.ioQueues.firstOrNull { it.deviceName == ioDevice } ?: snap.ioQueues.firstOrNull()
        DeckPanel(
            title = stringResource(R.string.tuner_tag_io),
            ledColor = BrutalistColors.SignalAccent
        ) {
            if (snap.ioQueues.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    for (q in snap.ioQueues) {
                        DeckChip(
                            text = "/sys/block/${q.deviceName}",
                            selected = ioDevice == q.deviceName,
                            onClick = { onIoDeviceChange(q.deviceName) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            Text(
                text = "I/O Scheduler ($ioDevice): $ioSched",
                style = DeckType.DataMono,
                color = BrutalistColors.BoneInk
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                val scheds = activeQueue?.availableSchedulers ?: listOf("mq-deadline", "kyber", "bfq", "none")
                for (s in scheds) {
                    DeckChip(
                        text = s,
                        selected = ioSched == s,
                        onClick = { onIoSchedChange(s) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "read_ahead_kb: $readAheadKb KB · iostats=${if (disableIoStats) "0 (FAST)" else "1"}",
                style = DeckType.DataMono,
                color = BrutalistColors.BoneInk
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                for (ra in listOf(64, 128, 256, 512)) {
                    DeckChip(
                        text = "${ra}K",
                        selected = readAheadKb == ra,
                        onClick = { onReadAheadChange(ra) },
                        modifier = Modifier.weight(1f)
                    )
                }
                DeckChip(
                    text = if (disableIoStats) "IOSTATS: OFF" else "IOSTATS: ON",
                    selected = disableIoStats,
                    onClick = { onDisableIoStatsChange(!disableIoStats) }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Window / Animator Scale: ${animScale}x",
                style = DeckType.DataMono,
                color = BrutalistColors.BoneInk
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                for (sc in listOf(0.0f, 0.25f, 0.5f, 1.0f)) {
                    DeckChip(
                        text = "${sc}x",
                        selected = animScale == sc,
                        onClick = { onAnimScaleChange(sc) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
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
    onRunArtCompile: () -> Unit,
    onCopyScript: (String) -> Unit,
    onExportScript: (TunerPreset, String) -> Unit
) {
    val context = LocalContext.current
    val generatedScript = remember(scriptPreset, snap) {
        KernelTunerEngine.buildAdbScriptForPreset(context, scriptPreset, snap)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 01 // NON-ROOT ADB / SHIZUKU ENGINE STATUS
        DeckPanel(
            title = stringResource(R.string.tuner_tag_adb_status),
            ledColor = if (snap.privilege.hasWriteSecureSettings) BrutalistColors.StatusNominal else BrutalistColors.SignalAccent
        ) {
            KeyValueRow(
                "WRITE_SECURE_SETTINGS",
                if (snap.privilege.hasWriteSecureSettings) "ACTIVE (IN-APP DIRECT)" else "PENDING ADB GRANT",
                if (snap.privilege.hasWriteSecureSettings) BrutalistColors.StatusNominal else BrutalistColors.StatusCaution
            )
            KeyValueRow(
                "SHIZUKU PACKAGE",
                if (snap.privilege.isShizukuInstalled) "INSTALLED (moe.shizuku.privileged.api)" else "NOT INSTALLED"
            )
            KeyValueRow(
                "CACHED APPS FREEZER",
                snap.sysFlags.cachedAppsFreezer.uppercase(Locale.US),
                if (snap.sysFlags.cachedAppsFreezer == "enabled") BrutalistColors.StatusNominal else BrutalistColors.StatusCaution
            )
            KeyValueRow(
                "ANIMATION SCALES",
                "${snap.sysFlags.windowAnimScale}x / ${snap.sysFlags.transitionAnimScale}x / ${snap.sysFlags.animatorDurationScale}x"
            )

            Spacer(modifier = Modifier.height(8.dp))
            DeckButton(
                text = stringResource(R.string.tuner_btn_art_compile),
                onClick = onRunArtCompile,
                primary = snap.privilege.hasRootSu,
                enabled = !busyAction,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // 02 // 1-CLICK ADB / SHIZUKU / LADB BOOST SCRIPT GENERATOR
        DeckPanel(
            title = stringResource(R.string.tuner_tag_adb_gen),
            ledColor = BrutalistColors.SignalAccent
        ) {
            Text(
                text = stringResource(R.string.tuner_adb_gen_desc),
                style = DeckType.Caption,
                color = BrutalistColors.TungstenMute
            )
            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                for ((p, lbl) in listOf(
                    TunerPreset.MAX_FPS_GAMING to "MAX FPS",
                    TunerPreset.ULTRA_SMOOTH_UI to "120HZ FLUID",
                    TunerPreset.COLD_SILICON_BATTERY to "ECO COLD"
                )) {
                    DeckChip(
                        text = lbl,
                        selected = scriptPreset == p,
                        onClick = { onSelectPreset(p) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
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
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = statusBanner,
                    style = DeckType.DataMono,
                    color = BrutalistColors.StatusNominal
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BrutalistColors.ObsidianBg, RoundedCornerShape(2.dp))
                    .border(1.dp, BrutalistColors.HairlineBorder, RoundedCornerShape(2.dp))
                    .padding(10.dp)
            ) {
                Text(
                    text = generatedScript,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = BrutalistColors.BoneInk
                )
            }
        }
    }
}
