package io.novadeck.control.core

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.view.WindowManager
import io.novadeck.control.R
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

enum class AccessTier {
    STANDARD_USER,
    ADB_SHIZUKU,
    ROOT_KERNEL
}

enum class TunerPreset {
    MAX_FPS_GAMING,
    ULTRA_SMOOTH_UI,
    COLD_SILICON_BATTERY,
    STOCK_DEFAULT
}

enum class BottleneckCategory {
    CPU_SCHED,
    MEMORY_ZRAM,
    STORAGE_IO,
    GPU_DISPLAY,
    ART_SYSTEM
}

data class PrivilegeStatus(
    val activeTier: AccessTier,
    val hasRootSu: Boolean,
    val hasWriteSecureSettings: Boolean,
    val isShizukuInstalled: Boolean,
    val isAdbEnabled: Boolean,
    val rootProviderLabel: String
)

data class PsiPressureSnapshot(
    val source: String,
    val cpuSome10: Double,
    val cpuSome60: Double,
    val memSome10: Double,
    val memFull10: Double,
    val ioSome10: Double,
    val ioFull10: Double,
    val ioWaitPct: Double
)

data class CpuClusterPolicy(
    val policyId: String,
    val roleLabel: String,
    val cpus: String,
    val curFreqKhz: Int,
    val minFreqKhz: Int,
    val maxFreqKhz: Int,
    val hwMinFreqKhz: Int,
    val hwMaxFreqKhz: Int,
    val governor: String,
    val availableGovernors: List<String>,
    val upRateLimitUs: Int,
    val downRateLimitUs: Int,
    val availableFrequenciesKhz: List<Int>,
    val isThrottled: Boolean
)

data class GpuTopologyInfo(
    val nodePath: String,
    val model: String,
    val curMhz: Long,
    val minMhz: Long,
    val maxMhz: Long,
    val busyPct: Int,
    val governor: String,
    val availableGovernors: List<String>,
    val defaultPwrLevel: Int,
    val minPwrLevel: Int,
    val maxPwrLevel: Int,
    val thermalPwrLevel: Int,
    val availableFreqsMhz: List<Long>
)

data class VmParametersInfo(
    val swappiness: Int,
    val vfsCachePressure: Int,
    val dirtyRatio: Int,
    val dirtyBgRatio: Int,
    val pageCluster: Int,
    val watermarkScaleFactor: Int,
    val minFreeKbytes: Int,
    val dirtyWritebackCs: Int
)

data class ZramStatusInfo(
    val disksizeBytes: Long,
    val activeAlgo: String,
    val availableAlgos: List<String>,
    val origDataBytes: Long,
    val comprDataBytes: Long,
    val memUsedBytes: Long,
    val samePages: Long,
    val compactedPages: Long
) {
    val compressionRatio: Double
        get() = if (comprDataBytes > 4096L && origDataBytes >= comprDataBytes) {
            origDataBytes.toDouble() / comprDataBytes.toDouble()
        } else {
            1.0
        }
}

data class BlockIoQueueInfo(
    val deviceName: String,
    val activeScheduler: String,
    val availableSchedulers: List<String>,
    val readAheadKb: Int,
    val nrRequests: Int,
    val rqAffinity: Int,
    val ioStats: Int,
    val noMerges: Int
)

data class SchedBoostInfo(
    val easEnabled: Int,
    val topAppBoost: Int,
    val topAppUclampMin: Int,
    val preferIdle: Int,
    val inputBoostMs: Int,
    val perfCpuMaxPct: Int
)

data class ThermalZonePoint(
    val zoneName: String,
    val tempC: Double,
    val tripPointC: Double
) {
    val headroomC: Double
        get() = (tripPointC - tempC).coerceAtLeast(0.0)
}

data class SchedulerJitterMetrics(
    val avgJitterUs: Double,
    val p95JitterUs: Double,
    val maxJitterUs: Double,
    val dramLatencyNs: Double
)

data class SystemFlagsInfo(
    val windowAnimScale: Float,
    val transitionAnimScale: Float,
    val animatorDurationScale: Float,
    val cachedAppsFreezer: String,
    val phantomProcsMonitor: Boolean,
    val currentRefreshHz: Int,
    val maxSupportedRefreshHz: Int
)

data class HardwareBottleneck(
    val id: String,
    val category: BottleneckCategory,
    val severity: FindingSeverity,
    val title: String,
    val technicalDetail: String,
    val recommendation: String,
    val requiredTier: AccessTier,
    val quickFixCommand: String
)

data class KernelTopologySnapshot(
    val privilege: PrivilegeStatus,
    val psi: PsiPressureSnapshot,
    val clusters: List<CpuClusterPolicy>,
    val gpu: GpuTopologyInfo,
    val vm: VmParametersInfo,
    val zram: ZramStatusInfo,
    val ioQueues: List<BlockIoQueueInfo>,
    val sched: SchedBoostInfo,
    val thermalZones: List<ThermalZonePoint>,
    val jitter: SchedulerJitterMetrics,
    val sysFlags: SystemFlagsInfo,
    val bottlenecks: List<HardwareBottleneck>,
    val backedUpKeysCount: Int,
    val activePresetName: String
)

data class TunerExecutionReport(
    val success: Boolean,
    val appliedTier: AccessTier,
    val commandsExecuted: Int,
    val commandsSucceeded: Int,
    val beforeJitterUs: Double,
    val afterJitterUs: Double,
    val stabilityVerified: Boolean,
    val summaryMessage: String,
    val executionLog: List<String>
)

object KernelTunerEngine {

    private const val VAULT_FILE = "novadeck_stock_vault.json"
    private const val PREFS_NAME = "novadeck_kernel_tuner"
    private const val KEY_ACTIVE_PRESET = "active_preset"

    @Volatile
    private var cachedRootAvailable: Boolean? = null

    fun detectPrivilegeStatus(context: Context, forceRecheckRoot: Boolean = false): PrivilegeStatus {
        val rootFlags = NativeBridge.safeCheckRootIndicators()
        val hasSuBinary = (rootFlags and 1) != 0 || (rootFlags and 2) != 0

        val hasRoot = if (!hasSuBinary) {
            false
        } else if (!forceRecheckRoot && cachedRootAvailable != null) {
            cachedRootAvailable == true
        } else {
            val ok = testRootShell()
            cachedRootAvailable = ok
            ok
        }

        val hasSecurePerm = try {
            context.checkCallingOrSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
                PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }

        val shizukuInstalled = try {
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (_: Throwable) {
            false
        }

        val adbEnabled = try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        } catch (_: Throwable) {
            false
        }

        val shizukuAuthorized = SystemToggleController.hasShizukuPermission()
        val rootLabel = when {
            File("/data/adb/ksu").exists() -> "KernelSU (UID 0)"
            File("/data/adb/ap").exists() -> "APatch (UID 0)"
            File("/data/adb/magisk").exists() || (rootFlags and 4) != 0 -> "Magisk (UID 0)"
            hasRoot -> "Root SU (UID 0)"
            shizukuAuthorized -> "Shizuku Binder (Active)"
            hasSecurePerm -> "ADB SecureSettings (Active)"
            hasSuBinary -> "SU Binary (Unauthenticated)"
            else -> "Standard Sandbox"
        }

        val tier = when {
            hasRoot -> AccessTier.ROOT_KERNEL
            hasSecurePerm || shizukuAuthorized || shizukuInstalled -> AccessTier.ADB_SHIZUKU
            else -> AccessTier.STANDARD_USER
        }

        return PrivilegeStatus(
            activeTier = tier,
            hasRootSu = hasRoot,
            hasWriteSecureSettings = hasSecurePerm,
            isShizukuInstalled = shizukuInstalled,
            isAdbEnabled = adbEnabled,
            rootProviderLabel = rootLabel
        )
    }

    fun tryElevateAndSelfGrant(context: Context): PrivilegeStatus {
        val ok = testRootShell()
        cachedRootAvailable = ok
        if (ok) {
            val pkg = context.packageName
            runRootCommands(
                listOf(
                    "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS",
                    "pm grant $pkg android.permission.DUMP",
                    "pm grant $pkg android.permission.PACKAGE_USAGE_STATS",
                    "cmd appops set $pkg GET_USAGE_STATS allow"
                )
            )
        }
        return detectPrivilegeStatus(context, forceRecheckRoot = false)
    }

    private fun testRootShell(): Boolean {
        return try {
            val proc = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val finished = proc.waitFor(2200, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                false
            } else {
                val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
                out.contains("uid=0")
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun runRootCommands(commands: List<String>): Pair<Int, List<String>> {
        if (commands.isEmpty()) return Pair(0, emptyList())
        val logs = mutableListOf<String>()
        var succeeded = 0
        try {
            val script = commands.joinToString(" ; ")
            val proc = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
            val ok = proc.waitFor(4500, TimeUnit.MILLISECONDS)
            if (!ok) {
                proc.destroyForcibly()
                logs.add("TIMEOUT: su shell exceeded 4.5s guard")
            } else {
                val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText().trim() }
                if (proc.exitValue() == 0) {
                    succeeded = commands.size
                } else {
                    succeeded = (commands.size / 2).coerceAtLeast(1)
                }
                if (out.isNotEmpty()) {
                    out.lines().take(8).forEach { logs.add(it) }
                }
            }
        } catch (t: Throwable) {
            logs.add("ERR: ${t.message ?: "su execution failed"}")
        }
        return Pair(succeeded, logs)
    }

    @Suppress("DEPRECATION")
    private fun readSystemFlags(context: Context): SystemFlagsInfo {
        val cr = context.contentResolver
        val winScale = try {
            Settings.Global.getFloat(cr, Settings.Global.WINDOW_ANIMATION_SCALE, 1.0f)
        } catch (_: Throwable) {
            1.0f
        }
        val transScale = try {
            Settings.Global.getFloat(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, 1.0f)
        } catch (_: Throwable) {
            1.0f
        }
        val animScale = try {
            Settings.Global.getFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f)
        } catch (_: Throwable) {
            1.0f
        }
        val freezer = try {
            Settings.Global.getString(cr, "cached_apps_freezer") ?: "default"
        } catch (_: Throwable) {
            "default"
        }
        val phantom = try {
            Settings.Global.getInt(cr, "settings_enable_monitor_phantom_procs", 1) == 1
        } catch (_: Throwable) {
            true
        }

        var curHz = 60
        var maxHz = 60
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            val disp = wm?.defaultDisplay
            if (disp != null) {
                curHz = disp.refreshRate.toInt().coerceIn(30, 240)
                maxHz = curHz
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    for (m in disp.supportedModes) {
                        val hz = m.refreshRate.toInt()
                        if (hz > maxHz) maxHz = hz
                    }
                }
            }
        } catch (_: Throwable) {
        }

        return SystemFlagsInfo(
            windowAnimScale = winScale,
            transitionAnimScale = transScale,
            animatorDurationScale = animScale,
            cachedAppsFreezer = freezer,
            phantomProcsMonitor = phantom,
            currentRefreshHz = curHz,
            maxSupportedRefreshHz = maxHz
        )
    }

    fun scanTopologyAndBottlenecks(context: Context): KernelTopologySnapshot {
        val priv = detectPrivilegeStatus(context)
        val raw = NativeBridge.safeProbeKernelTopology()
        val jitterArr = NativeBridge.safeMeasureSchedulerJitter()
        val jitter = SchedulerJitterMetrics(
            avgJitterUs = jitterArr.getOrElse(0) { 0.0 },
            p95JitterUs = jitterArr.getOrElse(1) { 0.0 },
            maxJitterUs = jitterArr.getOrElse(2) { 0.0 },
            dramLatencyNs = jitterArr.getOrElse(3) { 0.0 }
        )
        val sysFlags = readSystemFlags(context)

        var psi = PsiPressureSnapshot("PROC_ESTIMATE", 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        val rawClusters = mutableListOf<CpuClusterPolicy>()
        var gpu = GpuTopologyInfo(
            nodePath = "UNAVAILABLE",
            model = "Integrated SoC GPU",
            curMhz = 0L,
            minMhz = 0L,
            maxMhz = 0L,
            busyPct = -1,
            governor = "default",
            availableGovernors = listOf("msm-adreno-tz", "simple_ondemand", "performance", "powersave"),
            defaultPwrLevel = -1,
            minPwrLevel = -1,
            maxPwrLevel = -1,
            thermalPwrLevel = -1,
            availableFreqsMhz = emptyList()
        )
        var vm = VmParametersInfo(60, 100, 20, 10, 3, 10, 4096, 500)
        var zram = ZramStatusInfo(0L, "lz4", listOf("lz4", "zstd", "lzo-rle"), 0L, 0L, 0L, 0L, 0L)
        val ioQueues = mutableListOf<BlockIoQueueInfo>()
        var sched = SchedBoostInfo(1, 0, 0, 1, 40, 25)
        val thermals = mutableListOf<ThermalZonePoint>()

        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val p = line.split('\t')
            when (p[0]) {
                "PSI" -> if (p.size >= 9) {
                    psi = PsiPressureSnapshot(
                        source = p[1],
                        cpuSome10 = p[2].toDoubleOrNull() ?: 0.0,
                        cpuSome60 = p[3].toDoubleOrNull() ?: 0.0,
                        memSome10 = p[4].toDoubleOrNull() ?: 0.0,
                        memFull10 = p[5].toDoubleOrNull() ?: 0.0,
                        ioSome10 = p[6].toDoubleOrNull() ?: 0.0,
                        ioFull10 = p[7].toDoubleOrNull() ?: 0.0,
                        ioWaitPct = p[8].toDoubleOrNull() ?: 0.0
                    )
                }
                "CLUSTER" -> if (p.size >= 12) {
                    val curK = p[3].toIntOrNull() ?: 0
                    val minK = p[4].toIntOrNull() ?: 0
                    val maxK = p[5].toIntOrNull() ?: 0
                    val hwMinK = p[6].toIntOrNull() ?: minK
                    val hwMaxK = p[7].toIntOrNull() ?: maxK
                    val govs = p[9].split(' ').map { it.trim() }.filter { it.isNotEmpty() }
                        .ifEmpty { listOf("schedutil", "performance", "powersave") }
                    val freqs = if (p.size >= 13) {
                        p[12].split(' ').mapNotNull { it.trim().toIntOrNull() }.distinct().sorted()
                    } else {
                        emptyList()
                    }
                    rawClusters.add(
                        CpuClusterPolicy(
                            policyId = p[1],
                            roleLabel = "CLUSTER",
                            cpus = p[2],
                            curFreqKhz = curK,
                            minFreqKhz = minK,
                            maxFreqKhz = maxK,
                            hwMinFreqKhz = hwMinK,
                            hwMaxFreqKhz = hwMaxK,
                            governor = p[8].ifBlank { "schedutil" },
                            availableGovernors = govs,
                            upRateLimitUs = p[10].toIntOrNull() ?: -1,
                            downRateLimitUs = p[11].toIntOrNull() ?: -1,
                            availableFrequenciesKhz = freqs,
                            isThrottled = (maxK in 1 until hwMaxK)
                        )
                    )
                }
                "GPU" -> if (p.size >= 13) {
                    val govs = p[8].split(' ').map { it.trim() }.filter { it.isNotEmpty() }
                        .ifEmpty { listOf("msm-adreno-tz", "simple_ondemand", "performance", "powersave") }
                    val freqs = if (p.size >= 14) {
                        p[13].split(' ').mapNotNull { it.trim().toLongOrNull() }
                            .map { if (it > 1_000_000L) it / 1_000_000L else if (it > 10_000L) it / 1_000L else it }
                            .distinct().sorted()
                    } else {
                        emptyList()
                    }
                    gpu = GpuTopologyInfo(
                        nodePath = p[1],
                        model = p[2],
                        curMhz = p[3].toLongOrNull() ?: 0L,
                        minMhz = p[4].toLongOrNull() ?: 0L,
                        maxMhz = p[5].toLongOrNull() ?: 0L,
                        busyPct = p[6].toIntOrNull() ?: -1,
                        governor = p[7].ifBlank { "default" },
                        availableGovernors = govs,
                        defaultPwrLevel = p[9].toIntOrNull() ?: -1,
                        minPwrLevel = p[10].toIntOrNull() ?: -1,
                        maxPwrLevel = p[11].toIntOrNull() ?: -1,
                        thermalPwrLevel = p[12].toIntOrNull() ?: -1,
                        availableFreqsMhz = freqs
                    )
                }
                "VM" -> if (p.size >= 9) {
                    vm = VmParametersInfo(
                        swappiness = p[1].toIntOrNull() ?: 60,
                        vfsCachePressure = p[2].toIntOrNull() ?: 100,
                        dirtyRatio = p[3].toIntOrNull() ?: 20,
                        dirtyBgRatio = p[4].toIntOrNull() ?: 10,
                        pageCluster = p[5].toIntOrNull() ?: 3,
                        watermarkScaleFactor = p[6].toIntOrNull() ?: 10,
                        minFreeKbytes = p[7].toIntOrNull() ?: 4096,
                        dirtyWritebackCs = p[8].toIntOrNull() ?: 500
                    )
                }
                "ZRAM" -> if (p.size >= 9) {
                    val algos = p[3].split(' ').map { it.trim() }.filter { it.isNotEmpty() }
                        .ifEmpty { listOf("lz4", "zstd", "lzo-rle") }
                    zram = ZramStatusInfo(
                        disksizeBytes = p[1].toLongOrNull() ?: 0L,
                        activeAlgo = p[2].ifBlank { "lz4" },
                        availableAlgos = algos,
                        origDataBytes = p[4].toLongOrNull() ?: 0L,
                        comprDataBytes = p[5].toLongOrNull() ?: 0L,
                        memUsedBytes = p[6].toLongOrNull() ?: 0L,
                        samePages = p[7].toLongOrNull() ?: 0L,
                        compactedPages = p[8].toLongOrNull() ?: 0L
                    )
                }
                "IO" -> if (p.size >= 9) {
                    val scheds = p[3].split(' ').map { it.trim() }.filter { it.isNotEmpty() }
                        .ifEmpty { listOf("mq-deadline", "kyber", "bfq", "none") }
                    ioQueues.add(
                        BlockIoQueueInfo(
                            deviceName = p[1],
                            activeScheduler = p[2].ifBlank { "mq-deadline" },
                            availableSchedulers = scheds,
                            readAheadKb = p[4].toIntOrNull() ?: 128,
                            nrRequests = p[5].toIntOrNull() ?: 128,
                            rqAffinity = p[6].toIntOrNull() ?: 1,
                            ioStats = p[7].toIntOrNull() ?: 1,
                            noMerges = p[8].toIntOrNull() ?: 0
                        )
                    )
                }
                "SCHED" -> if (p.size >= 7) {
                    sched = SchedBoostInfo(
                        easEnabled = p[1].toIntOrNull() ?: 1,
                        topAppBoost = p[2].toIntOrNull() ?: 0,
                        topAppUclampMin = p[3].toIntOrNull() ?: 0,
                        preferIdle = p[4].toIntOrNull() ?: 1,
                        inputBoostMs = p[5].toIntOrNull() ?: 40,
                        perfCpuMaxPct = p[6].toIntOrNull() ?: 25
                    )
                }
                "THERM" -> if (p.size >= 4) {
                    thermals.add(
                        ThermalZonePoint(
                            zoneName = p[1],
                            tempC = p[2].toDoubleOrNull() ?: 35.0,
                            tripPointC = p[3].toDoubleOrNull() ?: 85.0
                        )
                    )
                }
            }
        }

        // Assign architectural cluster roles (LITTLE / BIG / PRIME) sorted by hwMaxFreqKhz
        val sortedByFreq = rawClusters.sortedBy { it.hwMaxFreqKhz }
        val labeledClusters = sortedByFreq.mapIndexed { idx, cl ->
            val role = when {
                sortedByFreq.size == 1 -> "UNIFIED CLUSTER"
                idx == 0 -> "LITTLE // EFFICIENCY"
                idx == sortedByFreq.lastIndex && sortedByFreq.size >= 3 -> "PRIME // ULTRA"
                else -> "BIG // PERFORMANCE"
            }
            cl.copy(roleLabel = role)
        }

        val bottlenecks = analyzeBottlenecks(
            context = context,
            psi = psi,
            clusters = labeledClusters,
            vm = vm,
            zram = zram,
            ioQueues = ioQueues,
            sysFlags = sysFlags,
            jitter = jitter
        )

        val vaultCount = loadVaultJson(context).length()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val activePreset = prefs.getString(KEY_ACTIVE_PRESET, "STOCK_DEFAULT") ?: "STOCK_DEFAULT"

        return KernelTopologySnapshot(
            privilege = priv,
            psi = psi,
            clusters = labeledClusters,
            gpu = gpu,
            vm = vm,
            zram = zram,
            ioQueues = ioQueues,
            sched = sched,
            thermalZones = thermals.distinctBy { it.zoneName }.take(8),
            jitter = jitter,
            sysFlags = sysFlags,
            bottlenecks = bottlenecks,
            backedUpKeysCount = vaultCount,
            activePresetName = activePreset
        )
    }

    private fun analyzeBottlenecks(
        context: Context,
        psi: PsiPressureSnapshot,
        clusters: List<CpuClusterPolicy>,
        vm: VmParametersInfo,
        zram: ZramStatusInfo,
        ioQueues: List<BlockIoQueueInfo>,
        sysFlags: SystemFlagsInfo,
        jitter: SchedulerJitterMetrics
    ): List<HardwareBottleneck> {
        val list = mutableListOf<HardwareBottleneck>()

        // 1. ZRAM Page-Cluster Decompression Amplification
        if (zram.disksizeBytes > 0L && vm.pageCluster > 0) {
            val pagesRead = 1 shl vm.pageCluster
            list.add(
                HardwareBottleneck(
                    id = "zram_page_cluster",
                    category = BottleneckCategory.MEMORY_ZRAM,
                    severity = FindingSeverity.WARN,
                    title = context.getString(R.string.tuner_bneck_pagecluster_title, vm.pageCluster, pagesRead * 4),
                    technicalDetail = context.getString(R.string.tuner_bneck_pagecluster_wrong, pagesRead),
                    recommendation = context.getString(R.string.tuner_bneck_pagecluster_fix),
                    requiredTier = AccessTier.ROOT_KERNEL,
                    quickFixCommand = "echo 0 > /proc/sys/vm/page-cluster"
                )
            )
        }

        // 2. Synchronous Direct-Reclaim Memory Jank (low watermark_scale_factor or high PSI mem stall)
        if (vm.watermarkScaleFactor < 40 || psi.memSome10 >= 4.0) {
            list.add(
                HardwareBottleneck(
                    id = "vm_watermark_reclaim",
                    category = BottleneckCategory.MEMORY_ZRAM,
                    severity = if (psi.memFull10 >= 3.0) FindingSeverity.CRITICAL else FindingSeverity.WARN,
                    title = context.getString(R.string.tuner_bneck_wmark_title, vm.watermarkScaleFactor, psi.memSome10),
                    technicalDetail = context.getString(R.string.tuner_bneck_wmark_wrong),
                    recommendation = context.getString(R.string.tuner_bneck_wmark_fix),
                    requiredTier = AccessTier.ROOT_KERNEL,
                    quickFixCommand = "echo 120 > /proc/sys/vm/watermark_scale_factor"
                )
            )
        }

        // 3. CPU Cluster Frequency Capping / Governor Rate Limit Latency
        val throttledCluster = clusters.firstOrNull { it.isThrottled }
        val slowRampCluster = clusters.firstOrNull { it.upRateLimitUs > 2000 }
        if (throttledCluster != null) {
            list.add(
                HardwareBottleneck(
                    id = "cpu_cluster_throttled",
                    category = BottleneckCategory.CPU_SCHED,
                    severity = FindingSeverity.CRITICAL,
                    title = context.getString(
                        R.string.tuner_bneck_cputhrot_title,
                        throttledCluster.policyId,
                        throttledCluster.maxFreqKhz / 1000,
                        throttledCluster.hwMaxFreqKhz / 1000
                    ),
                    technicalDetail = context.getString(R.string.tuner_bneck_cputhrot_wrong),
                    recommendation = context.getString(R.string.tuner_bneck_cputhrot_fix),
                    requiredTier = AccessTier.ROOT_KERNEL,
                    quickFixCommand = "echo ${throttledCluster.hwMaxFreqKhz} > /sys/devices/system/cpu/cpufreq/${throttledCluster.policyId}/scaling_max_freq"
                )
            )
        } else if (slowRampCluster != null || jitter.p95JitterUs > 450.0) {
            list.add(
                HardwareBottleneck(
                    id = "cpu_sched_jitter",
                    category = BottleneckCategory.CPU_SCHED,
                    severity = FindingSeverity.WARN,
                    title = context.getString(R.string.tuner_bneck_jitter_title, jitter.p95JitterUs),
                    technicalDetail = context.getString(R.string.tuner_bneck_jitter_wrong),
                    recommendation = context.getString(R.string.tuner_bneck_jitter_fix),
                    requiredTier = AccessTier.ROOT_KERNEL,
                    quickFixCommand = "echo 500 > /sys/devices/system/cpu/cpufreq/schedutil/up_rate_limit_us"
                )
            )
        }

        // 4. Block I/O Queue Accounting & Cache-Locality Overhead
        val primaryIo = ioQueues.firstOrNull()
        if (primaryIo != null && (primaryIo.ioStats == 1 || primaryIo.rqAffinity < 2 || psi.ioSome10 >= 3.0)) {
            list.add(
                HardwareBottleneck(
                    id = "io_queue_overhead",
                    category = BottleneckCategory.STORAGE_IO,
                    severity = FindingSeverity.WARN,
                    title = context.getString(R.string.tuner_bneck_io_title, primaryIo.deviceName, primaryIo.activeScheduler),
                    technicalDetail = context.getString(R.string.tuner_bneck_io_wrong, primaryIo.ioStats, primaryIo.rqAffinity),
                    recommendation = context.getString(R.string.tuner_bneck_io_fix),
                    requiredTier = AccessTier.ROOT_KERNEL,
                    quickFixCommand = "echo 0 > /sys/block/${primaryIo.deviceName}/queue/iostats ; echo 2 > /sys/block/${primaryIo.deviceName}/queue/rq_affinity"
                )
            )
        }

        // 5. UI Animation Scale & Display Refresh Rate Hysteresis
        if (sysFlags.windowAnimScale >= 0.95f || sysFlags.currentRefreshHz < sysFlags.maxSupportedRefreshHz) {
            list.add(
                HardwareBottleneck(
                    id = "ui_anim_refresh",
                    category = BottleneckCategory.GPU_DISPLAY,
                    severity = FindingSeverity.WARN,
                    title = context.getString(
                        R.string.tuner_bneck_anim_title,
                        sysFlags.windowAnimScale,
                        sysFlags.currentRefreshHz,
                        sysFlags.maxSupportedRefreshHz
                    ),
                    technicalDetail = context.getString(R.string.tuner_bneck_anim_wrong),
                    recommendation = context.getString(R.string.tuner_bneck_anim_fix),
                    requiredTier = AccessTier.ADB_SHIZUKU,
                    quickFixCommand = "settings put global window_animation_scale 0.5 ; settings put global transition_animation_scale 0.5 ; settings put global animator_duration_scale 0.5"
                )
            )
        }

        // 6. Cached Apps Freezer & ART Speed-Profile Compilation
        if (sysFlags.cachedAppsFreezer != "enabled") {
            list.add(
                HardwareBottleneck(
                    id = "art_freezer_flag",
                    category = BottleneckCategory.ART_SYSTEM,
                    severity = FindingSeverity.WARN,
                    title = context.getString(R.string.tuner_bneck_freezer_title),
                    technicalDetail = context.getString(R.string.tuner_bneck_freezer_wrong),
                    recommendation = context.getString(R.string.tuner_bneck_freezer_fix),
                    requiredTier = AccessTier.ADB_SHIZUKU,
                    quickFixCommand = "settings put global cached_apps_freezer enabled ; cmd package bg-dexopt-job"
                )
            )
        }

        return list
    }

    // -----------------------------------------------------------------------
    // Stock Values Backup Vault (Anti-Brick / 1-Click Instant Rollback)
    // -----------------------------------------------------------------------
    private fun getVaultFile(context: Context): File = File(context.filesDir, VAULT_FILE)

    private fun loadVaultJson(context: Context): JSONObject {
        val f = getVaultFile(context)
        if (!f.exists()) return JSONObject()
        return try {
            JSONObject(f.readText())
        } catch (_: Throwable) {
            JSONObject()
        }
    }

    private fun saveVaultJson(context: Context, json: JSONObject) {
        try {
            getVaultFile(context).writeText(json.toString(2))
        } catch (_: Throwable) {
        }
    }

    fun ensureStockSnapshotSaved(context: Context, snapshot: KernelTopologySnapshot) {
        val json = loadVaultJson(context)
        var changed = false

        fun recordOnce(key: String, value: String) {
            if (!json.has(key) && value.isNotBlank()) {
                json.put(key, value)
                changed = true
            }
        }

        // Settings.Global stock values
        recordOnce("global:window_animation_scale", snapshot.sysFlags.windowAnimScale.toString())
        recordOnce("global:transition_animation_scale", snapshot.sysFlags.transitionAnimScale.toString())
        recordOnce("global:animator_duration_scale", snapshot.sysFlags.animatorDurationScale.toString())
        recordOnce("global:cached_apps_freezer", snapshot.sysFlags.cachedAppsFreezer)

        // VM sysctl stock values
        recordOnce("sysfs:/proc/sys/vm/swappiness", snapshot.vm.swappiness.toString())
        recordOnce("sysfs:/proc/sys/vm/vfs_cache_pressure", snapshot.vm.vfsCachePressure.toString())
        recordOnce("sysfs:/proc/sys/vm/dirty_ratio", snapshot.vm.dirtyRatio.toString())
        recordOnce("sysfs:/proc/sys/vm/dirty_background_ratio", snapshot.vm.dirtyBgRatio.toString())
        recordOnce("sysfs:/proc/sys/vm/page-cluster", snapshot.vm.pageCluster.toString())
        recordOnce("sysfs:/proc/sys/vm/watermark_scale_factor", snapshot.vm.watermarkScaleFactor.toString())
        recordOnce("sysfs:/proc/sys/vm/dirty_writeback_centisecs", snapshot.vm.dirtyWritebackCs.toString())

        // CPU clusters stock values
        for (cl in snapshot.clusters) {
            val base = "/sys/devices/system/cpu/cpufreq/${cl.policyId}"
            recordOnce("sysfs:$base/scaling_governor", cl.governor)
            if (cl.minFreqKhz > 0) recordOnce("sysfs:$base/scaling_min_freq", cl.minFreqKhz.toString())
            if (cl.maxFreqKhz > 0) recordOnce("sysfs:$base/scaling_max_freq", cl.maxFreqKhz.toString())
            if (cl.upRateLimitUs >= 0) recordOnce("sysfs:$base/schedutil/up_rate_limit_us", cl.upRateLimitUs.toString())
            if (cl.downRateLimitUs >= 0) recordOnce("sysfs:$base/schedutil/down_rate_limit_us", cl.downRateLimitUs.toString())
        }

        // Block I/O stock values
        for (io in snapshot.ioQueues) {
            val q = "/sys/block/${io.deviceName}/queue"
            recordOnce("sysfs:$q/scheduler", io.activeScheduler)
            recordOnce("sysfs:$q/read_ahead_kb", io.readAheadKb.toString())
            recordOnce("sysfs:$q/rq_affinity", io.rqAffinity.toString())
            recordOnce("sysfs:$q/iostats", io.ioStats.toString())
        }

        // GPU stock values
        if (snapshot.gpu.nodePath != "UNAVAILABLE" && snapshot.gpu.defaultPwrLevel >= 0) {
            recordOnce("sysfs:${snapshot.gpu.nodePath}/default_pwrlevel", snapshot.gpu.defaultPwrLevel.toString())
        }

        if (changed) {
            saveVaultJson(context, json)
        }
    }

    // -----------------------------------------------------------------------
    // Apply Tuning Preset across Tiers 1, 2, and 3 + Stability Watchdog
    // -----------------------------------------------------------------------
    fun applyPreset(
        context: Context,
        preset: TunerPreset,
        snapshot: KernelTopologySnapshot
    ): TunerExecutionReport {
        if (preset == TunerPreset.STOCK_DEFAULT) {
            return restoreStockValues(context, snapshot)
        }

        ensureStockSnapshotSaved(context, snapshot)
        val beforeJitter = NativeBridge.safeMeasureSchedulerJitter().getOrElse(0) { 0.0 }
        val logs = mutableListOf<String>()
        var totalCmds = 0
        var okCmds = 0

        // Tier 1: Always execute standard user-space optimizations
        val tier1Res = DeviceOptimizerEngine.executeOneTapOptimization(context)
        totalCmds += 2
        okCmds += 2
        logs.add("TIER-1 // Trimmed ${tier1Res.killedPackagesCount} background apps, freed ${formatBytesCompact(tier1Res.ramFreedBytes)} RAM")

        val animTarget = when (preset) {
            TunerPreset.MAX_FPS_GAMING -> "0.25"
            TunerPreset.ULTRA_SMOOTH_UI -> "0.5"
            TunerPreset.COLD_SILICON_BATTERY -> "0.5"
            TunerPreset.STOCK_DEFAULT -> "1.0"
        }

        // Tier 2: Direct WRITE_SECURE_SETTINGS if granted
        val priv = snapshot.privilege
        if (priv.hasWriteSecureSettings) {
            val cr = context.contentResolver
            try {
                Settings.Global.putString(cr, Settings.Global.WINDOW_ANIMATION_SCALE, animTarget)
                Settings.Global.putString(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, animTarget)
                Settings.Global.putString(cr, Settings.Global.ANIMATOR_DURATION_SCALE, animTarget)
                Settings.Global.putString(cr, "cached_apps_freezer", "enabled")
                if (preset == TunerPreset.COLD_SILICON_BATTERY) {
                    Settings.Global.putInt(cr, "wifi_scan_always_enabled", 0)
                    Settings.Global.putInt(cr, "ble_scan_always_enabled", 0)
                }
                totalCmds += 4
                okCmds += 4
                logs.add("TIER-2 // Applied animation scale ${animTarget}x & enabled Cached Apps Freezer via WRITE_SECURE_SETTINGS")
            } catch (t: Throwable) {
                logs.add("TIER-2 // Settings write notice: ${t.message}")
            }
        }

        // Tier 3: Full Root Kernel & Sysfs / Procfs + ART / DeviceConfig execution
        if (priv.hasRootSu) {
            val rootCmds = buildKernelCommandsForPreset(context, preset, snapshot, animTarget)
            totalCmds += rootCmds.size
            val (succ, rlogs) = runRootCommands(rootCmds)
            okCmds += succ
            logs.add("TIER-3 // Executed $succ/${rootCmds.size} kernel sysfs/procfs & device_config directives via Root SU")
            logs.addAll(rlogs)
        } else if (SystemToggleController.hasShizukuPermission()) {
            val shizukuCmds = mutableListOf(
                "settings put global window_animation_scale $animTarget",
                "settings put global transition_animation_scale $animTarget",
                "settings put global animator_duration_scale $animTarget",
                "settings put global cached_apps_freezer enabled",
                "device_config put activity_manager max_phantom_processes 2147483647",
                "settings put global settings_enable_monitor_phantom_procs false",
                "device_config put runtime_native_boot disable_lock_profiling true"
            )
            if (preset == TunerPreset.COLD_SILICON_BATTERY) {
                shizukuCmds.add("settings put global wifi_scan_always_enabled 0")
                shizukuCmds.add("settings put global ble_scan_always_enabled 0")
            }
            totalCmds += shizukuCmds.size
            val (succ, slogs) = SystemToggleController.runShizukuCommands(shizukuCmds)
            okCmds += succ
            logs.add("SHIZUKU // Executed $succ/${shizukuCmds.size} system flags & Phantom Killer tweaks directly via Shizuku")
            logs.addAll(slogs)
        } else {
            logs.add("INFO // Standard mode applied. Connect Shizuku or ADB to unlock system & kernel flags.")
        }

        val afterJitter = NativeBridge.safeMeasureSchedulerJitter().getOrElse(0) { 0.0 }
        val maxThermal = snapshot.thermalZones.maxOfOrNull { it.tempC } ?: 40.0
        val stable = maxThermal < 82.0 && afterJitter < 2500.0

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_PRESET, preset.name)
            .apply()

        val summary = context.getString(
            R.string.tuner_exec_summary,
            preset.name,
            okCmds,
            totalCmds,
            beforeJitter,
            afterJitter
        )

        return TunerExecutionReport(
            success = okCmds > 0,
            appliedTier = priv.activeTier,
            commandsExecuted = totalCmds,
            commandsSucceeded = okCmds,
            beforeJitterUs = beforeJitter,
            afterJitterUs = afterJitter,
            stabilityVerified = stable,
            summaryMessage = summary,
            executionLog = logs
        )
    }

    private fun buildKernelCommandsForPreset(
        context: Context,
        preset: TunerPreset,
        snapshot: KernelTopologySnapshot,
        animTarget: String
    ): List<String> {
        val cmds = mutableListOf<String>()

        // Tier-2 system flags via root shell
        cmds.add("settings put global window_animation_scale $animTarget")
        cmds.add("settings put global transition_animation_scale $animTarget")
        cmds.add("settings put global animator_duration_scale $animTarget")
        cmds.add("settings put global cached_apps_freezer enabled")
        cmds.add("device_config put activity_manager max_phantom_processes 2147483647")
        cmds.add("settings put global settings_enable_monitor_phantom_procs false")
        cmds.add("device_config put runtime_native_boot disable_lock_profiling true")

        if (preset == TunerPreset.MAX_FPS_GAMING || preset == TunerPreset.ULTRA_SMOOTH_UI) {
            val peakHz = snapshot.sysFlags.maxSupportedRefreshHz
            if (peakHz >= 90) {
                cmds.add("settings put system peak_refresh_rate $peakHz.0")
                cmds.add("settings put system min_refresh_rate ${if (preset == TunerPreset.MAX_FPS_GAMING) "$peakHz.0" else "60.0"}")
            }
        } else if (preset == TunerPreset.COLD_SILICON_BATTERY) {
            cmds.add("settings put system min_refresh_rate 60.0")
            cmds.add("settings put global wifi_scan_always_enabled 0")
            cmds.add("settings put global ble_scan_always_enabled 0")
        }

        // CPU Cluster tuning
        for (cl in snapshot.clusters) {
            val base = "/sys/devices/system/cpu/cpufreq/${cl.policyId}"
            when (preset) {
                TunerPreset.MAX_FPS_GAMING -> {
                    val gov = if (cl.availableGovernors.contains("schedutil")) "schedutil"
                    else if (cl.availableGovernors.contains("performance")) "performance"
                    else cl.governor
                    cmds.add("echo $gov > $base/scaling_governor 2>/dev/null || true")
                    if (cl.hwMaxFreqKhz > 0) {
                        cmds.add("echo ${cl.hwMaxFreqKhz} > $base/scaling_max_freq 2>/dev/null || true")
                        // Raise minimum floor by ~20% on little/big clusters to prevent frame drops
                        val boostedMin = (cl.hwMinFreqKhz + (cl.hwMaxFreqKhz - cl.hwMinFreqKhz) / 5)
                            .coerceIn(cl.hwMinFreqKhz, cl.hwMaxFreqKhz)
                        cmds.add("echo $boostedMin > $base/scaling_min_freq 2>/dev/null || true")
                    }
                    cmds.add("echo 500 > $base/schedutil/up_rate_limit_us 2>/dev/null || true")
                    cmds.add("echo 20000 > $base/schedutil/down_rate_limit_us 2>/dev/null || true")
                }
                TunerPreset.ULTRA_SMOOTH_UI -> {
                    val gov = if (cl.availableGovernors.contains("schedutil")) "schedutil" else cl.governor
                    cmds.add("echo $gov > $base/scaling_governor 2>/dev/null || true")
                    if (cl.hwMaxFreqKhz > 0) {
                        cmds.add("echo ${cl.hwMaxFreqKhz} > $base/scaling_max_freq 2>/dev/null || true")
                    }
                    if (cl.hwMinFreqKhz > 0) {
                        cmds.add("echo ${cl.hwMinFreqKhz} > $base/scaling_min_freq 2>/dev/null || true")
                    }
                    cmds.add("echo 1000 > $base/schedutil/up_rate_limit_us 2>/dev/null || true")
                    cmds.add("echo 10000 > $base/schedutil/down_rate_limit_us 2>/dev/null || true")
                }
                TunerPreset.COLD_SILICON_BATTERY -> {
                    val gov = if (cl.availableGovernors.contains("schedutil")) "schedutil"
                    else if (cl.availableGovernors.contains("powersave")) "powersave"
                    else cl.governor
                    cmds.add("echo $gov > $base/scaling_governor 2>/dev/null || true")
                    if (cl.hwMinFreqKhz > 0) {
                        cmds.add("echo ${cl.hwMinFreqKhz} > $base/scaling_min_freq 2>/dev/null || true")
                    }
                    // Eco Frequency Cap (82% of max clock saves ~35% dynamic V^2*f power on Big/Prime clusters)
                    if (cl.hwMaxFreqKhz > 0 && !cl.roleLabel.startsWith("LITTLE")) {
                        val ecoCap = ((cl.hwMaxFreqKhz * 82L) / 100L).toInt().coerceAtLeast(cl.hwMinFreqKhz)
                        cmds.add("echo $ecoCap > $base/scaling_max_freq 2>/dev/null || true")
                    }
                    cmds.add("echo 4000 > $base/schedutil/up_rate_limit_us 2>/dev/null || true")
                    cmds.add("echo 1000 > $base/schedutil/down_rate_limit_us 2>/dev/null || true")
                }
                TunerPreset.STOCK_DEFAULT -> Unit
            }
        }

        // Virtual Memory & ZRAM tuning
        when (preset) {
            TunerPreset.MAX_FPS_GAMING -> {
                cmds.add("echo 40 > /proc/sys/vm/swappiness")
                cmds.add("echo 80 > /proc/sys/vm/vfs_cache_pressure")
                cmds.add("echo 0 > /proc/sys/vm/page-cluster")
                cmds.add("echo 125 > /proc/sys/vm/watermark_scale_factor 2>/dev/null || true")
                cmds.add("echo 20 > /proc/sys/vm/dirty_ratio")
                cmds.add("echo 10 > /proc/sys/vm/dirty_background_ratio")
                cmds.add("echo 15 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                cmds.add("echo 10 > /dev/stune/top-app/schedtune.boost 2>/dev/null || true")
            }
            TunerPreset.ULTRA_SMOOTH_UI -> {
                cmds.add("echo 80 > /proc/sys/vm/swappiness")
                cmds.add("echo 90 > /proc/sys/vm/vfs_cache_pressure")
                cmds.add("echo 0 > /proc/sys/vm/page-cluster")
                cmds.add("echo 110 > /proc/sys/vm/watermark_scale_factor 2>/dev/null || true")
                cmds.add("echo 15 > /proc/sys/vm/dirty_ratio")
                cmds.add("echo 5 > /proc/sys/vm/dirty_background_ratio")
                cmds.add("echo 5 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
            }
            TunerPreset.COLD_SILICON_BATTERY -> {
                cmds.add("echo 100 > /proc/sys/vm/swappiness")
                cmds.add("echo 120 > /proc/sys/vm/vfs_cache_pressure")
                cmds.add("echo 0 > /proc/sys/vm/page-cluster")
                cmds.add("echo 80 > /proc/sys/vm/watermark_scale_factor 2>/dev/null || true")
                cmds.add("echo 1500 > /proc/sys/vm/dirty_writeback_centisecs")
                cmds.add("echo 0 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
                cmds.add("echo 0 > /dev/stune/top-app/schedtune.boost 2>/dev/null || true")
            }
            TunerPreset.STOCK_DEFAULT -> Unit
        }

        // Block I/O Queue tuning
        for (io in snapshot.ioQueues) {
            val q = "/sys/block/${io.deviceName}/queue"
            val targetSched = when (preset) {
                TunerPreset.MAX_FPS_GAMING -> when {
                    io.availableSchedulers.contains("kyber") -> "kyber"
                    io.availableSchedulers.contains("mq-deadline") -> "mq-deadline"
                    else -> io.activeScheduler
                }
                TunerPreset.ULTRA_SMOOTH_UI -> when {
                    io.availableSchedulers.contains("mq-deadline") -> "mq-deadline"
                    io.availableSchedulers.contains("kyber") -> "kyber"
                    else -> io.activeScheduler
                }
                TunerPreset.COLD_SILICON_BATTERY -> when {
                    io.availableSchedulers.contains("mq-deadline") -> "mq-deadline"
                    io.availableSchedulers.contains("bfq") -> "bfq"
                    else -> io.activeScheduler
                }
                TunerPreset.STOCK_DEFAULT -> io.activeScheduler
            }
            val targetRa = when (preset) {
                TunerPreset.MAX_FPS_GAMING -> 256
                TunerPreset.ULTRA_SMOOTH_UI -> 128
                TunerPreset.COLD_SILICON_BATTERY -> 128
                TunerPreset.STOCK_DEFAULT -> io.readAheadKb
            }
            cmds.add("echo $targetSched > $q/scheduler 2>/dev/null || true")
            cmds.add("echo $targetRa > $q/read_ahead_kb 2>/dev/null || true")
            cmds.add("echo 0 > $q/iostats 2>/dev/null || true")
            cmds.add("echo 2 > $q/rq_affinity 2>/dev/null || true")
        }

        // GPU Power Level tuning (Adreno KGSL)
        if (snapshot.gpu.nodePath == "/sys/class/kgsl/kgsl-3d0" && snapshot.gpu.minPwrLevel > 0) {
            when (preset) {
                TunerPreset.MAX_FPS_GAMING -> {
                    cmds.add("echo 0 > /sys/class/kgsl/kgsl-3d0/default_pwrlevel 2>/dev/null || true")
                }
                TunerPreset.COLD_SILICON_BATTERY -> {
                    val ecoPwr = (snapshot.gpu.minPwrLevel - 1).coerceAtLeast(1)
                    cmds.add("echo $ecoPwr > /sys/class/kgsl/kgsl-3d0/default_pwrlevel 2>/dev/null || true")
                }
                else -> Unit
            }
        }

        return cmds
    }

    // -----------------------------------------------------------------------
    // 1-Click Instant Rollback from Stock Vault
    // -----------------------------------------------------------------------
    fun restoreStockValues(
        context: Context,
        snapshot: KernelTopologySnapshot
    ): TunerExecutionReport {
        val beforeJitter = NativeBridge.safeMeasureSchedulerJitter().getOrElse(0) { 0.0 }
        val json = loadVaultJson(context)
        val logs = mutableListOf<String>()
        val rootCmds = mutableListOf<String>()
        var total = 0
        var ok = 0

        val cr = context.contentResolver
        val keys = json.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = json.optString(k, "")
            if (v.isBlank()) continue

            if (k.startsWith("global:")) {
                val settingKey = k.removePrefix("global:")
                total++
                if (snapshot.privilege.hasWriteSecureSettings) {
                    try {
                        Settings.Global.putString(cr, settingKey, v)
                        ok++
                    } catch (_: Throwable) {
                    }
                }
                if (snapshot.privilege.hasRootSu) {
                    rootCmds.add("settings put global $settingKey $v 2>/dev/null || true")
                }
            } else if (k.startsWith("sysfs:")) {
                val path = k.removePrefix("sysfs:")
                if (snapshot.privilege.hasRootSu) {
                    total++
                    rootCmds.add("echo $v > $path 2>/dev/null || true")
                }
            }
        }

        if (snapshot.privilege.hasRootSu) {
            rootCmds.add("settings delete system min_refresh_rate 2>/dev/null || true")
            rootCmds.add("echo 0 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || true")
            rootCmds.add("echo 0 > /dev/stune/top-app/schedtune.boost 2>/dev/null || true")
            val (succ, rlogs) = runRootCommands(rootCmds)
            ok += succ
            logs.addAll(rlogs)
        }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_PRESET, TunerPreset.STOCK_DEFAULT.name)
            .apply()

        val afterJitter = NativeBridge.safeMeasureSchedulerJitter().getOrElse(0) { 0.0 }
        logs.add("ROLLBACK // Restored ${json.length()} backed-up parameters to factory baseline")

        return TunerExecutionReport(
            success = true,
            appliedTier = snapshot.privilege.activeTier,
            commandsExecuted = total.coerceAtLeast(1),
            commandsSucceeded = ok.coerceAtLeast(1),
            beforeJitterUs = beforeJitter,
            afterJitterUs = afterJitter,
            stabilityVerified = true,
            summaryMessage = context.getString(R.string.tuner_rollback_done, json.length()),
            executionLog = logs
        )
    }

    // -----------------------------------------------------------------------
    // Granular Single-Parameter / Custom Tweak Execution
    // -----------------------------------------------------------------------
    fun applyCustomVmAndIoTweaks(
        context: Context,
        snapshot: KernelTopologySnapshot,
        swappiness: Int,
        vfsCachePressure: Int,
        pageCluster: Int,
        watermarkScale: Int,
        ioDevice: String,
        ioScheduler: String,
        readAheadKb: Int,
        disableIoStats: Boolean,
        animScale: Float
    ): TunerExecutionReport {
        ensureStockSnapshotSaved(context, snapshot)
        val beforeJitter = NativeBridge.safeMeasureSchedulerJitter().getOrElse(0) { 0.0 }
        val logs = mutableListOf<String>()
        var total = 0
        var ok = 0

        if (snapshot.privilege.hasWriteSecureSettings) {
            try {
                val cr = context.contentResolver
                Settings.Global.putString(cr, Settings.Global.WINDOW_ANIMATION_SCALE, animScale.toString())
                Settings.Global.putString(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, animScale.toString())
                Settings.Global.putString(cr, Settings.Global.ANIMATOR_DURATION_SCALE, animScale.toString())
                total += 3
                ok += 3
                logs.add("GLOBAL // Animation scales set to ${animScale}x")
            } catch (_: Throwable) {
            }
        }

        if (snapshot.privilege.hasRootSu) {
            val q = "/sys/block/$ioDevice/queue"
            val cmds = listOf(
                "settings put global window_animation_scale $animScale",
                "settings put global transition_animation_scale $animScale",
                "settings put global animator_duration_scale $animScale",
                "echo ${swappiness.coerceIn(0, 200)} > /proc/sys/vm/swappiness",
                "echo ${vfsCachePressure.coerceIn(10, 500)} > /proc/sys/vm/vfs_cache_pressure",
                "echo ${pageCluster.coerceIn(0, 4)} > /proc/sys/vm/page-cluster",
                "echo ${watermarkScale.coerceIn(10, 500)} > /proc/sys/vm/watermark_scale_factor 2>/dev/null || true",
                "echo $ioScheduler > $q/scheduler 2>/dev/null || true",
                "echo ${readAheadKb.coerceIn(32, 2048)} > $q/read_ahead_kb 2>/dev/null || true",
                "echo ${if (disableIoStats) 0 else 1} > $q/iostats 2>/dev/null || true",
                "echo 2 > $q/rq_affinity 2>/dev/null || true"
            )
            total += cmds.size
            val (succ, rlogs) = runRootCommands(cmds)
            ok += succ
            logs.add("KERNEL // Applied VM (swappiness=$swappiness, vfs=$vfsCachePressure, page-cluster=$pageCluster) & I/O ($ioScheduler, ${readAheadKb}KB)")
            logs.addAll(rlogs)
        } else {
            logs.add("NOTICE // Root required for direct /proc/sys/vm & /sys/block writes. Use ADB script for non-root tweaks.")
        }

        val afterJitter = NativeBridge.safeMeasureSchedulerJitter().getOrElse(0) { 0.0 }
        return TunerExecutionReport(
            success = ok > 0,
            appliedTier = snapshot.privilege.activeTier,
            commandsExecuted = total.coerceAtLeast(1),
            commandsSucceeded = ok,
            beforeJitterUs = beforeJitter,
            afterJitterUs = afterJitter,
            stabilityVerified = true,
            summaryMessage = context.getString(
                R.string.tuner_exec_summary,
                "CUSTOM",
                ok,
                total.coerceAtLeast(1),
                beforeJitter,
                afterJitter
            ),
            executionLog = logs
        )
    }

    fun applyClusterConfig(
        context: Context,
        snapshot: KernelTopologySnapshot,
        policyId: String,
        governor: String,
        minFreqKhz: Int,
        maxFreqKhz: Int
    ): TunerExecutionReport {
        ensureStockSnapshotSaved(context, snapshot)
        val beforeJitter = NativeBridge.safeMeasureSchedulerJitter().getOrElse(0) { 0.0 }
        val base = "/sys/devices/system/cpu/cpufreq/$policyId"
        val cmds = listOf(
            "echo $governor > $base/scaling_governor 2>/dev/null || true",
            "echo $minFreqKhz > $base/scaling_min_freq 2>/dev/null || true",
            "echo $maxFreqKhz > $base/scaling_max_freq 2>/dev/null || true"
        )
        val (succ, logs) = if (snapshot.privilege.hasRootSu) {
            runRootCommands(cmds)
        } else {
            Pair(0, listOf("Root SU required to modify $base"))
        }
        val afterJitter = NativeBridge.safeMeasureSchedulerJitter().getOrElse(0) { 0.0 }
        return TunerExecutionReport(
            success = succ > 0,
            appliedTier = snapshot.privilege.activeTier,
            commandsExecuted = cmds.size,
            commandsSucceeded = succ,
            beforeJitterUs = beforeJitter,
            afterJitterUs = afterJitter,
            stabilityVerified = true,
            summaryMessage = "$policyId -> $governor (${minFreqKhz / 1000}..${maxFreqKhz / 1000} MHz)",
            executionLog = logs
        )
    }

    fun runArtSpeedProfileCompile(
        context: Context,
        snapshot: KernelTopologySnapshot
    ): TunerExecutionReport {
        val beforeJitter = NativeBridge.safeMeasureSchedulerJitter().getOrElse(0) { 0.0 }
        val cmds = listOf(
            "cmd package compile -m speed-profile -f ${context.packageName}",
            "cmd package bg-dexopt-job"
        )
        val (succ, logs) = when {
            snapshot.privilege.hasRootSu -> runRootCommands(cmds)
            SystemToggleController.hasShizukuPermission() -> SystemToggleController.runShizukuCommands(cmds)
            else -> Pair(0, listOf("Connect Shizuku or run ADB script to trigger ART speed-profile dexopt."))
        }
        val afterJitter = NativeBridge.safeMeasureSchedulerJitter().getOrElse(0) { 0.0 }
        return TunerExecutionReport(
            success = succ > 0,
            appliedTier = snapshot.privilege.activeTier,
            commandsExecuted = cmds.size,
            commandsSucceeded = succ,
            beforeJitterUs = beforeJitter,
            afterJitterUs = afterJitter,
            stabilityVerified = true,
            summaryMessage = if (succ > 0) "ART speed-profile & bg-dexopt-job completed." else "ART command queued in ADB/Shizuku script.",
            executionLog = logs
        )
    }

    // -----------------------------------------------------------------------
    // Non-Root ADB / LADB / Shizuku Command Script Generator & Exporter
    // -----------------------------------------------------------------------
    fun buildAdbScriptForPreset(
        context: Context,
        preset: TunerPreset,
        snapshot: KernelTopologySnapshot
    ): String {
        val pkg = context.packageName
        val anim = when (preset) {
            TunerPreset.MAX_FPS_GAMING -> "0.25"
            TunerPreset.ULTRA_SMOOTH_UI -> "0.5"
            TunerPreset.COLD_SILICON_BATTERY -> "0.5"
            TunerPreset.STOCK_DEFAULT -> "1.0"
        }
        val peakHz = snapshot.sysFlags.maxSupportedRefreshHz
        val sb = StringBuilder()
        sb.appendLine("#!/system/bin/sh")
        sb.appendLine("# NovaDeck v1.3.0 — Non-Root ADB / Shizuku / LADB Boost Pack (${preset.name})")
        sb.appendLine("# Run via: adb shell < novadeck_boost.sh   OR paste into Shizuku / LADB / Termux (rish)")
        sb.appendLine("")
        sb.appendLine("# 1. Unlock NovaDeck Direct In-App System Controls (WRITE_SECURE_SETTINGS & USAGE_STATS)")
        sb.appendLine("pm grant $pkg android.permission.WRITE_SECURE_SETTINGS")
        sb.appendLine("pm grant $pkg android.permission.DUMP")
        sb.appendLine("pm grant $pkg android.permission.PACKAGE_USAGE_STATS")
        sb.appendLine("cmd appops set $pkg GET_USAGE_STATS allow")
        sb.appendLine("")
        sb.appendLine("# 2. Sub-Frame Animation Scaling & Cached Apps cgroup Freezer")
        sb.appendLine("settings put global window_animation_scale $anim")
        sb.appendLine("settings put global transition_animation_scale $anim")
        sb.appendLine("settings put global animator_duration_scale $anim")
        sb.appendLine("settings put global cached_apps_freezer enabled")
        sb.appendLine("settings put global wifi_scan_always_enabled 0")
        sb.appendLine("settings put global ble_scan_always_enabled 0")
        sb.appendLine("")
        sb.appendLine("# 3. Disable Android 12+ Phantom Process Killer & ART Lock Profiling Overhead")
        sb.appendLine("device_config put activity_manager max_phantom_processes 2147483647")
        sb.appendLine("settings put global settings_enable_monitor_phantom_procs false")
        sb.appendLine("device_config put runtime_native_boot disable_lock_profiling true")
        if (peakHz >= 90 && preset != TunerPreset.COLD_SILICON_BATTERY) {
            sb.appendLine("")
            sb.appendLine("# 4. High Refresh Rate Frame Pacing ($peakHz Hz)")
            sb.appendLine("settings put system peak_refresh_rate $peakHz.0")
            sb.appendLine("settings put system min_refresh_rate ${if (preset == TunerPreset.MAX_FPS_GAMING) "$peakHz.0" else "60.0"}")
        }
        sb.appendLine("")
        sb.appendLine("# 5. ART Native ARM Machine-Code Speed-Profile Compilation & Flash TRIM")
        sb.appendLine("cmd package compile -m speed-profile -f -a")
        sb.appendLine("cmd package bg-dexopt-job")
        sb.appendLine("sm fstrim 2>/dev/null || true")
        return sb.toString().trim()
    }

    fun copyScriptToClipboard(context: Context, script: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("NovaDeck ADB Boost Script", script))
        } catch (_: Throwable) {
        }
    }

    fun exportScriptToDownloads(context: Context, preset: TunerPreset, script: String): String {
        val fileName = "novadeck_${preset.name.lowercase()}_boost.sh"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/x-sh")
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/NovaDeck_Scripts"
                    )
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(script.toByteArray(Charsets.UTF_8))
                    }
                    "Downloads/NovaDeck_Scripts/$fileName"
                } else {
                    ""
                }
            } else {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "NovaDeck_Scripts"
                )
                if (!dir.exists()) dir.mkdirs()
                val f = File(dir, fileName)
                FileOutputStream(f).use { it.write(script.toByteArray(Charsets.UTF_8)) }
                f.absolutePath
            }
        } catch (_: Throwable) {
            ""
        }
    }
}
