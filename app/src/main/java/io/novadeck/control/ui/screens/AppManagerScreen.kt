package io.novadeck.control.ui.screens

import android.app.ActivityManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import io.novadeck.control.R
import io.novadeck.control.core.AppRiskProfile
import io.novadeck.control.core.DeviceOptimizerEngine
import io.novadeck.control.core.NativeBridge
import io.novadeck.control.core.SystemToggleController
import io.novadeck.control.core.formatBytesCompact
import io.novadeck.control.ui.components.DeckButton
import io.novadeck.control.ui.components.DeckChip
import io.novadeck.control.ui.components.DeckPanel
import io.novadeck.control.ui.components.KeyValueRow
import io.novadeck.control.ui.theme.BrutalistColors
import io.novadeck.control.ui.theme.DeckType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class InstalledAppEntry(
    val label: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val firstInstallTime: Long,
    val lastUpdateTime: Long,
    val apkPath: String,
    val apkSizeBytes: Long,
    val isSystem: Boolean,
    val splitCount: Int
)

private data class LeftoverEntry(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val kind: String
)

private val IconMemoryCache = LruCache<String, ImageBitmap>(80)

@Composable
fun AppManagerScreen(
    requestedTab: Int = 0,
    requestNonce: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var loading by remember { mutableStateOf(true) }
    var allApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }
    var riskProfiles by remember { mutableStateOf<Map<String, AppRiskProfile>>(emptyMap()) }
    var leftovers by remember { mutableStateOf<List<LeftoverEntry>>(emptyList()) }
    var sortBySize by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var inspectedApp by remember { mutableStateOf<InstalledAppEntry?>(null) }

    // 0=USER, 1=SYSTEM, 2=AUTORUN, 3=UNUSED/BLOAT, 4=LEFTOVERS
    val pagerState = rememberPagerState(initialPage = requestedTab.coerceIn(0, 4), pageCount = { 5 })
    LaunchedEffect(requestNonce, requestedTab) {
        val target = requestedTab.coerceIn(0, 4)
        if (pagerState.currentPage != target) {
            pagerState.animateScrollToPage(target)
        }
    }
    val activeTab = pagerState.currentPage

    val selectedPackages = remember { mutableStateListOf<String>() }
    val uninstallQueue = remember { mutableStateListOf<String>() }
    var uninstallStep by remember { mutableIntStateOf(0) }

    val uninstallLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (uninstallQueue.isNotEmpty()) {
            uninstallStep++
        } else {
            refreshTrigger++
        }
    }

    LaunchedEffect(uninstallStep) {
        if (uninstallStep > 0 && uninstallQueue.isNotEmpty()) {
            val nextPkg = uninstallQueue.removeAt(0)
            selectedPackages.remove(nextPkg)
            uninstallLauncher.launch(Intent(Intent.ACTION_DELETE, Uri.parse("package:$nextPkg")))
        }
    }

    LaunchedEffect(refreshTrigger) {
        loading = true
        val (apps, profiles, left) = withContext(Dispatchers.IO) {
            val loaded = loadInstalledApps(context)
            val prof = DeviceOptimizerEngine.analyzePackages(context)
            val pkgSet = loaded.mapTo(HashSet()) { it.packageName }
            Triple(loaded, prof, scanLeftoversAndApks(pkgSet))
        }
        allApps = apps
        riskProfiles = profiles
        leftovers = left
        loading = false
    }

    fun filteredForPage(page: Int): List<InstalledAppEntry> {
        val q = query.trim().lowercase()
        val base = when (page) {
            0 -> allApps.filter { !it.isSystem }
            1 -> allApps.filter { it.isSystem }
            2 -> allApps.filter { riskProfiles[it.packageName]?.isAutorun == true }
            3 -> allApps.filter { riskProfiles[it.packageName]?.unnecessaryReasons?.isNotEmpty() == true }
            else -> emptyList()
        }.filter { app ->
            q.isEmpty() || app.label.lowercase().contains(q) || app.packageName.lowercase().contains(q)
        }
        return when {
            page == 2 -> base.sortedWith(
                compareByDescending<InstalledAppEntry> { riskProfiles[it.packageName]?.isRunning == true }
                    .thenByDescending { it.apkSizeBytes }
            )
            page == 3 -> base.sortedWith(
                compareByDescending<InstalledAppEntry> { riskProfiles[it.packageName]?.unnecessaryReasons?.size ?: 0 }
                    .thenByDescending { it.apkSizeBytes }
            )
            sortBySize -> base.sortedByDescending { it.apkSizeBytes }
            else -> base.sortedBy { it.label.lowercase() }
        }
    }

    val hasUsageAccess = remember(refreshTrigger) { DeviceOptimizerEngine.hasUsageStatsPermission(context) }
    val autorunCount = remember(riskProfiles) { riskProfiles.values.count { it.isAutorun } }
    val bloatCount = remember(riskProfiles) { riskProfiles.values.count { it.unnecessaryReasons.isNotEmpty() } }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            DeckPanel(
                title = stringResource(R.string.apps_tag_controls),
                ledColor = BrutalistColors.SignalAccent,
                headerAction = {
                    DeckChip(text = "↻", selected = false, onClick = { refreshTrigger++ })
                }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BrutalistColors.ObsidianBg, RoundedCornerShape(12.dp))
                        .border(1.dp, BrutalistColors.HairlineBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 11.dp)
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = stringResource(R.string.apps_search_hint),
                            style = DeckType.DataMono,
                            color = BrutalistColors.GraphiteFaint
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = DeckType.DataMono,
                        cursorBrush = SolidColor(BrutalistColors.SignalAccent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    DeckChip(stringResource(R.string.apps_filter_user), activeTab == 0, { scope.launch { pagerState.animateScrollToPage(0) } })
                    DeckChip(stringResource(R.string.apps_filter_system), activeTab == 1, { scope.launch { pagerState.animateScrollToPage(1) } })
                    DeckChip("${stringResource(R.string.apps_filter_autorun)} ($autorunCount)", activeTab == 2, { scope.launch { pagerState.animateScrollToPage(2) } })
                    DeckChip("${stringResource(R.string.apps_filter_bloat)} ($bloatCount)", activeTab == 3, { scope.launch { pagerState.animateScrollToPage(3) } })
                    DeckChip("${stringResource(R.string.apps_filter_leftovers)} (${leftovers.size})", activeTab == 4, { scope.launch { pagerState.animateScrollToPage(4) } })
                }

                if (activeTab == 0 || activeTab == 1) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DeckChip(stringResource(R.string.apps_sort_size), sortBySize, { sortBySize = true }, accent = BrutalistColors.TitaniumTrace, modifier = Modifier.weight(1f))
                        DeckChip(stringResource(R.string.apps_sort_name), !sortBySize, { sortBySize = false }, accent = BrutalistColors.TitaniumTrace, modifier = Modifier.weight(1f))
                    }
                }

                if (selectedPackages.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    DeckButton(
                        text = stringResource(R.string.apps_batch_uninstall, selectedPackages.size),
                        onClick = {
                            uninstallQueue.clear()
                            uninstallQueue.addAll(selectedPackages)
                            uninstallStep++
                        },
                        danger = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (feedbackBanner != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = feedbackBanner ?: "", style = DeckType.Caption, color = BrutalistColors.StatusNominal)
                }
            }

            if (loading) {
                DeckPanel {
                    Text(text = stringResource(R.string.apps_loading), style = DeckType.Body)
                }
            } else {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 0,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) { page ->
                    if (page == 4) {
                        if (leftovers.isEmpty()) {
                            DeckPanel {
                                Text(text = stringResource(R.string.apps_no_leftovers), style = DeckType.Body)
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(leftovers, key = { it.path }) { item ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(BrutalistColors.CarbonSurface, RoundedCornerShape(2.dp))
                                            .border(1.dp, BrutalistColors.HairlineBorder, RoundedCornerShape(2.dp))
                                            .padding(10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text("[${item.kind}] ${item.name}", style = DeckType.DataMono, color = BrutalistColors.SignalAccent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${item.path} · ${formatBytesCompact(item.sizeBytes)}", style = DeckType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (item.kind == "APK") {
                                            DeckButton(
                                                text = stringResource(R.string.apps_btn_del),
                                                onClick = {
                                                    scope.launch {
                                                        val freed = withContext(Dispatchers.IO) { NativeBridge.safeCleanTempFiles(arrayOf(item.path)) }
                                                        feedbackBanner = "Deleted ${formatBytesCompact(freed)}"
                                                        refreshTrigger++
                                                    }
                                                },
                                                danger = true
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val pageList = remember(allApps, riskProfiles, page, sortBySize, query) {
                            filteredForPage(page)
                        }
                        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (page == 2 && pageList.isNotEmpty()) {
                                val runningCount = pageList.count { riskProfiles[it.packageName]?.isRunning == true }
                                DeckButton(
                                    text = stringResource(R.string.apps_btn_kill_all_auto, runningCount),
                                    onClick = {
                                        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                                        var k = 0
                                        for (a in pageList) {
                                            if (riskProfiles[a.packageName]?.isRunning == true && a.packageName != context.packageName) {
                                                try {
                                                    am?.killBackgroundProcesses(a.packageName)
                                                    k++
                                                } catch (_: Throwable) {
                                                }
                                            }
                                        }
                                        feedbackBanner = context.getString(R.string.apps_killed_msg, k)
                                        refreshTrigger++
                                    },
                                    primary = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            if (page == 3 && !hasUsageAccess) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(BrutalistColors.ObsidianBg, RoundedCornerShape(2.dp))
                                        .border(1.dp, BrutalistColors.StatusCaution, RoundedCornerShape(2.dp))
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(text = stringResource(R.string.apps_usage_hint), style = DeckType.Caption, color = BrutalistColors.StatusCaution)
                                    DeckButton(
                                        text = stringResource(R.string.apps_btn_grant_usage),
                                        onClick = { DeviceOptimizerEngine.openUsageAccessSettings(context) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }

                            if (page == 3 && pageList.isEmpty()) {
                                DeckPanel {
                                    Text(text = stringResource(R.string.apps_no_bloat), style = DeckType.Body)
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(pageList, key = { "${page}_${it.packageName}" }) { app ->
                                        val profile = riskProfiles[app.packageName]
                                        val isSelected = selectedPackages.contains(app.packageName)
                                        val iconBitmap by produceState<ImageBitmap?>(
                                            initialValue = IconMemoryCache.get(app.packageName),
                                            key1 = app.packageName
                                        ) {
                                            if (value == null) {
                                                value = withContext(Dispatchers.IO) {
                                                    try {
                                                        val bmp = context.packageManager
                                                            .getApplicationIcon(app.packageName)
                                                            .toBitmap(64, 64)
                                                            .asImageBitmap()
                                                        IconMemoryCache.put(app.packageName, bmp)
                                                        bmp
                                                    } catch (_: Throwable) {
                                                        null
                                                    }
                                                }
                                            }
                                        }

                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(BrutalistColors.CarbonSurface, RoundedCornerShape(14.dp))
                                                .border(
                                                    1.dp,
                                                    if (isSelected) BrutalistColors.SignalAccent else BrutalistColors.HairlineBorder,
                                                    RoundedCornerShape(14.dp)
                                                )
                                                .clickable { inspectedApp = app }
                                                .padding(14.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                                ) {
                                                    if (!app.isSystem && app.packageName != context.packageName) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(18.dp)
                                                                .background(
                                                                    if (isSelected) BrutalistColors.SignalAccent else BrutalistColors.ObsidianBg,
                                                                    RoundedCornerShape(2.dp)
                                                                )
                                                                .border(
                                                                    1.dp,
                                                                    if (isSelected) BrutalistColors.SignalAccent else BrutalistColors.ActiveBorder,
                                                                    RoundedCornerShape(2.dp)
                                                                )
                                                                .clickable {
                                                                    if (isSelected) selectedPackages.remove(app.packageName)
                                                                    else selectedPackages.add(app.packageName)
                                                                },
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            if (isSelected) {
                                                                Text("X", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 11.sp, color = BrutalistColors.ObsidianBg)
                                                            }
                                                        }
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                    }
                                                    if (iconBitmap != null) {
                                                        Image(bitmap = iconBitmap!!, contentDescription = app.label, modifier = Modifier.size(30.dp))
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                    }
                                                    Column {
                                                        Text(app.label, style = DeckType.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                        Text("${app.packageName} · v${app.versionName}", style = DeckType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                }
                                                Text(formatBytesCompact(app.apkSizeBytes), style = DeckType.DataMono, color = BrutalistColors.SignalAccent)
                                            }

                                            // Autorun or Bloatware diagnostic tags
                                            if (page == 2 && profile != null) {
                                                Spacer(modifier = Modifier.height(5.dp))
                                                Text(
                                                    text = if (profile.isRunning) {
                                                        stringResource(R.string.apps_autorun_running)
                                                    } else {
                                                        stringResource(R.string.apps_autorun_idle)
                                                    },
                                                    style = DeckType.Caption,
                                                    color = if (profile.isRunning) BrutalistColors.StatusCaution else BrutalistColors.TungstenMute
                                                )
                                            } else if (page == 3 && profile != null && profile.unnecessaryReasons.isNotEmpty()) {
                                                Spacer(modifier = Modifier.height(5.dp))
                                                Text(
                                                    text = profile.unnecessaryReasons.joinToString(" · "),
                                                    style = DeckType.Caption,
                                                    color = BrutalistColors.StatusCaution
                                                )
                                            }

                                            Spacer(modifier = Modifier.height(8.dp))
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                if (page == 2) {
                                                    DeckButton(
                                                        text = stringResource(R.string.apps_btn_stop_restrict),
                                                        onClick = {
                                                            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                                                            try { am?.killBackgroundProcesses(app.packageName) } catch (_: Throwable) {}
                                                            if (SystemToggleController.canFreezeOrRestrictPackages(context)) {
                                                                scope.launch {
                                                                    withContext(Dispatchers.IO) {
                                                                        SystemToggleController.restrictBackgroundAndDisableOem(context, app.packageName, disablePackage = false)
                                                                    }
                                                                    feedbackBanner = "✓ ${app.label}"
                                                                    refreshTrigger++
                                                                }
                                                            } else {
                                                                DeviceOptimizerEngine.openAppDetails(context, app.packageName)
                                                                refreshTrigger++
                                                            }
                                                        },
                                                        primary = true,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                } else {
                                                    DeckButton(
                                                        text = stringResource(R.string.apps_btn_backup),
                                                        onClick = {
                                                            scope.launch {
                                                                val res = withContext(Dispatchers.IO) { exportApkToDownloads(context, app) }
                                                                feedbackBanner = res
                                                            }
                                                        },
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    DeckButton(
                                                        text = stringResource(R.string.apps_btn_cache),
                                                        onClick = { DeviceOptimizerEngine.openAppDetails(context, app.packageName) },
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                }
                                                if (!app.isSystem && app.packageName != context.packageName) {
                                                    DeckButton(
                                                        text = stringResource(R.string.apps_btn_uninstall),
                                                        onClick = {
                                                            uninstallLauncher.launch(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")))
                                                        },
                                                        danger = true
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val app = inspectedApp
        if (app != null) {
            PackageInspectorModal(
                app = app,
                onDismiss = { inspectedApp = null },
                onExport = {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) { exportApkToDownloads(context, app) }
                        feedbackBanner = res
                    }
                },
                onShare = { scope.launch { shareApkFile(context, app) } },
                onOpenSystemInfo = { DeviceOptimizerEngine.openAppDetails(context, app.packageName) }
            )
        }
    }
}

@Composable
private fun PackageInspectorModal(
    app: InstalledAppEntry,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onOpenSystemInfo: () -> Unit
) {
    val context = LocalContext.current
    val perms = remember(app.packageName) {
        try {
            val pi = context.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            val req = pi.requestedPermissions ?: emptyArray()
            val fl = pi.requestedPermissionsFlags ?: IntArray(0)
            req.mapIndexed { idx, p ->
                val granted = idx < fl.size && (fl[idx] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                val shortName = p.substringAfterLast('.')
                if (granted) "[+] $shortName" else "[-] $shortName"
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }
    val df = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BrutalistColors.ObsidianBg.copy(alpha = 0.88f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        DeckPanel(
            title = "PKG // ${app.label}",
            ledColor = BrutalistColors.SignalAccent,
            borderColor = BrutalistColors.ActiveBorder,
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            headerAction = {
                DeckChip(text = stringResource(R.string.action_close), selected = false, onClick = onDismiss)
            }
        ) {
            KeyValueRow("PACKAGE", app.packageName)
            KeyValueRow("VERSION", "${app.versionName} (${app.versionCode})")
            KeyValueRow("SDK MIN / TARGET", "${app.minSdk} / ${app.targetSdk}")
            KeyValueRow("APK SIZE", "${formatBytesCompact(app.apkSizeBytes)} (splits: ${app.splitCount})")
            KeyValueRow("INSTALLED", df.format(Date(app.firstInstallTime)))
            KeyValueRow("UPDATED", df.format(Date(app.lastUpdateTime)))
            Spacer(modifier = Modifier.height(6.dp))
            Text("PATH: ${app.apkPath}", style = DeckType.Caption, color = BrutalistColors.TungstenMute)

            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DeckButton(stringResource(R.string.apps_btn_backup), onClick = onExport, primary = true, modifier = Modifier.weight(1f))
                DeckButton(stringResource(R.string.apps_btn_share), onClick = onShare, modifier = Modifier.weight(1f))
                DeckButton(stringResource(R.string.apps_btn_cache), onClick = onOpenSystemInfo, modifier = Modifier.weight(1f))
            }

            if (perms.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text("PERMISSIONS (${perms.size})", style = DeckType.IndexTag)
                Spacer(modifier = Modifier.height(4.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BrutalistColors.ObsidianBg, RoundedCornerShape(2.dp))
                        .border(1.dp, BrutalistColors.HairlineBorder, RoundedCornerShape(2.dp))
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    for (pm in perms.take(25)) {
                        Text(
                            text = pm,
                            style = DeckType.Caption,
                            color = if (pm.startsWith("[+]")) BrutalistColors.StatusNominal else BrutalistColors.GraphiteFaint
                        )
                    }
                }
            }
        }
    }
}

private fun loadInstalledApps(context: Context): List<InstalledAppEntry> {
    val pm = context.packageManager
    val pkgs = try {
        pm.getInstalledPackages(0)
    } catch (_: Throwable) {
        emptyList()
    }
    val out = ArrayList<InstalledAppEntry>(pkgs.size)
    for (pi in pkgs) {
        val ai = pi.applicationInfo ?: continue
        val srcPath = ai.sourceDir ?: continue
        val f = File(srcPath)
        var sz = if (f.exists()) f.length() else 0L
        val splits = ai.splitSourceDirs
        if (splits != null) {
            for (sp in splits) {
                val sf = File(sp)
                if (sf.exists()) sz += sf.length()
            }
        }
        val label = try {
            pm.getApplicationLabel(ai).toString()
        } catch (_: Throwable) {
            pi.packageName
        }
        val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        out.add(
            InstalledAppEntry(
                label = label,
                packageName = pi.packageName,
                versionName = pi.versionName ?: "1.0",
                versionCode = vCode,
                minSdk = ai.minSdkVersion,
                targetSdk = ai.targetSdkVersion,
                firstInstallTime = pi.firstInstallTime,
                lastUpdateTime = pi.lastUpdateTime,
                apkPath = srcPath,
                apkSizeBytes = sz,
                isSystem = isSys,
                splitCount = splits?.size ?: 0
            )
        )
    }
    return out
}

@Suppress("DEPRECATION")
private fun scanLeftoversAndApks(installedPkgs: Set<String>): List<LeftoverEntry> {
    val results = mutableListOf<LeftoverEntry>()
    val ext = Environment.getExternalStorageDirectory() ?: return results

    val dlDir = File(ext, Environment.DIRECTORY_DOWNLOADS)
    if (dlDir.exists() && dlDir.canRead()) {
        dlDir.walkTopDown().maxDepth(2).forEach { f ->
            if (f.isFile && f.name.endsWith(".apk", ignoreCase = true)) {
                results.add(LeftoverEntry(f.name, f.absolutePath, f.length(), "APK"))
            }
        }
    }

    val mediaDirs = listOf(File(ext, "Android/media"), File(ext, "Android/obb"))
    for (base in mediaDirs) {
        if (base.exists() && base.canRead()) {
            base.listFiles()?.forEach { sub ->
                if (sub.isDirectory && sub.name.contains('.') && !installedPkgs.contains(sub.name)) {
                    var bytes = 0L
                    sub.walkTopDown().maxDepth(3).forEach { if (it.isFile) bytes += it.length() }
                    results.add(LeftoverEntry(sub.name, sub.absolutePath, bytes, "ORPHAN DIR"))
                }
            }
        }
    }
    return results.sortedByDescending { it.sizeBytes }
}

private suspend fun shareApkFile(context: Context, app: InstalledAppEntry) {
    val uri = withContext(Dispatchers.IO) {
        try {
            val shareDir = File(context.cacheDir, "shared_apks").apply { mkdirs() }
            val safeName = app.label.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { app.packageName }
            val dst = File(shareDir, "${safeName}_v${app.versionName}.apk")
            FileInputStream(File(app.apkPath)).use { inp ->
                FileOutputStream(dst).use { out -> inp.copyTo(out, 65536) }
            }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dst)
        } catch (_: Throwable) {
            null
        }
    } ?: return

    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/vnd.android.package-archive"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, app.label))
}

private fun exportApkToDownloads(context: Context, app: InstalledAppEntry): String {
    val safeName = app.label.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { app.packageName }
    val safeVer = app.versionName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    val outFileName = "${safeName}_v${safeVer}.apk"
    val srcFile = File(app.apkPath)
    if (!srcFile.exists() || !srcFile.canRead()) {
        return context.getString(R.string.apps_backup_fail, "APK unreadable")
    }

    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, outFileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/NovaDeck_Backups")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return context.getString(R.string.apps_backup_fail, "MediaStore error")
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(srcFile).use { input -> input.copyTo(out, 65536) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "NovaDeck_Backups"
            )
            if (!dir.exists()) dir.mkdirs()
            val dst = File(dir, outFileName)
            FileInputStream(srcFile).use { input ->
                FileOutputStream(dst).use { out -> input.copyTo(out, 65536) }
            }
        }
        context.getString(R.string.apps_backup_ok, outFileName)
    } catch (t: Throwable) {
        context.getString(R.string.apps_backup_fail, t.message ?: "I/O error")
    }
}
