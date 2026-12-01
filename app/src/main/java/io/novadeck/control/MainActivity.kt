package io.novadeck.control

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.novadeck.control.core.AppUpdater
import io.novadeck.control.core.LocaleController
import io.novadeck.control.core.PerformanceTierController
import io.novadeck.control.core.TelemetryEngine
import io.novadeck.control.core.UpdateStatus
import io.novadeck.control.ui.components.SettingsOverlay
import io.novadeck.control.ui.components.TechnicalGridBackground
import io.novadeck.control.ui.components.UpdateModalDialog
import io.novadeck.control.ui.navigation.DeckRoute
import io.novadeck.control.ui.screens.AppManagerScreen
import io.novadeck.control.ui.screens.BenchmarkScreen
import io.novadeck.control.ui.screens.HardwareTesterScreen
import io.novadeck.control.ui.screens.HomeScreen
import io.novadeck.control.ui.screens.KernelTunerScreen
import io.novadeck.control.ui.screens.LiveMonitorScreen
import io.novadeck.control.ui.screens.PrivacyAuditScreen
import io.novadeck.control.ui.screens.StorageCheckerScreen
import io.novadeck.control.ui.theme.BrutalistColors
import io.novadeck.control.ui.theme.NovaDeckTheme
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val appInstance: NovaDeckApp
        get() = application as NovaDeckApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NovaDeckTheme {
                NovaDeckShell(
                    telemetry = appInstance.telemetryEngine,
                    perfController = appInstance.performanceController
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appInstance.performanceController.refresh()
        appInstance.telemetryEngine.start()
    }

    override fun onStop() {
        super.onStop()
        appInstance.telemetryEngine.stop()
    }
}

@Composable
private fun NovaDeckShell(
    telemetry: TelemetryEngine,
    perfController: PerformanceTierController
) {
    val routes = remember { DeckRoute.entries }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { routes.size })
    val scope = rememberCoroutineScope()

    var tunerTabReq by remember { mutableIntStateOf(0) }
    var tunerNonce by remember { mutableIntStateOf(0) }
    var monitorTabReq by remember { mutableIntStateOf(0) }
    var monitorNonce by remember { mutableIntStateOf(0) }
    var storageTabReq by remember { mutableIntStateOf(0) }
    var storageNonce by remember { mutableIntStateOf(0) }
    var appsTabReq by remember { mutableIntStateOf(0) }
    var appsNonce by remember { mutableIntStateOf(0) }
    var privacyTabReq by remember { mutableIntStateOf(0) }
    var privacyNonce by remember { mutableIntStateOf(0) }

    var isSwipeLocked by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showUpdater by remember { mutableStateOf(false) }

    fun navigateTo(route: DeckRoute, subTab: Int? = null) {
        if (subTab != null) {
            when (route) {
                DeckRoute.TUNER -> { tunerTabReq = subTab; tunerNonce++ }
                DeckRoute.MONITOR -> { monitorTabReq = subTab; monitorNonce++ }
                DeckRoute.STORAGE -> { storageTabReq = subTab; storageNonce++ }
                DeckRoute.APPS -> { appsTabReq = subTab; appsNonce++ }
                DeckRoute.PRIVACY -> { privacyTabReq = subTab; privacyNonce++ }
                else -> Unit
            }
        }
        val idx = routes.indexOf(route).coerceAtLeast(0)
        scope.launch { pagerState.animateScrollToPage(idx) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BrutalistColors.ObsidianBg)
    ) {
        TechnicalGridBackground(isUltraLite = perfController.isUltraLite)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            TopDeckBar(
                perfController = perfController,
                onOpenUpdater = { showUpdater = true },
                onOpenSettings = { showSettings = true }
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(BrutalistColors.HairlineBorder.copy(alpha = 0.65f))
            )

            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 0,
                userScrollEnabled = !isSwipeLocked && !showSettings && !showUpdater,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { page ->
                when (routes[page]) {
                    DeckRoute.HOME -> HomeScreen(
                        telemetry = telemetry,
                        perfController = perfController,
                        onNavigate = { route, subTab -> navigateTo(route, subTab) }
                    )
                    DeckRoute.TUNER -> KernelTunerScreen(
                        telemetry = telemetry,
                        requestedTab = tunerTabReq,
                        requestNonce = tunerNonce
                    )
                    DeckRoute.MONITOR -> LiveMonitorScreen(
                        telemetry = telemetry,
                        perfController = perfController,
                        requestedTab = monitorTabReq,
                        requestNonce = monitorNonce
                    )
                    DeckRoute.STORAGE -> StorageCheckerScreen(
                        telemetry = telemetry,
                        requestedTab = storageTabReq,
                        requestNonce = storageNonce
                    )
                    DeckRoute.APPS -> AppManagerScreen(
                        requestedTab = appsTabReq,
                        requestNonce = appsNonce
                    )
                    DeckRoute.HARDWARE -> HardwareTesterScreen(
                        perfController = perfController,
                        onSwipeLockChange = { locked -> isSwipeLocked = locked }
                    )
                    DeckRoute.PRIVACY -> PrivacyAuditScreen(
                        requestedTab = privacyTabReq,
                        requestNonce = privacyNonce
                    )
                    DeckRoute.BENCHMARK -> BenchmarkScreen(
                        telemetry = telemetry,
                        perfController = perfController
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(BrutalistColors.HairlineBorder.copy(alpha = 0.65f))
            )

            BottomDeckNav(
                activeRoute = routes[pagerState.currentPage],
                onSelect = { navigateTo(it) }
            )
        }

        if (showSettings) {
            SettingsOverlay(
                perfController = perfController,
                onOpenUpdater = { showUpdater = true },
                onDismiss = { showSettings = false }
            )
        }

        if (showUpdater) {
            UpdateModalDialog(onDismiss = { showUpdater = false })
        }
    }
}

@Composable
private fun TopDeckBar(
    perfController: PerformanceTierController,
    onOpenUpdater: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val currentLang = LocaleController.currentLanguageTag()
    val hasUpdate = AppUpdater.status == UpdateStatus.UPDATE_AVAILABLE

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(BrutalistColors.CarbonSurface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(BrutalistColors.SignalAccent)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "NovaDeck",
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = BrutalistColors.BoneInk
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (hasUpdate) BrutalistColors.SignalAccent else BrutalistColors.SteelElevated)
                    .border(
                        1.dp,
                        if (hasUpdate) BrutalistColors.SignalAccent else BrutalistColors.HairlineBorder,
                        RoundedCornerShape(10.dp)
                    )
                    .clickable(onClick = onOpenUpdater)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "v${BuildConfig.VERSION_NAME.removeSuffix("-debug")} ↻",
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = if (hasUpdate) BrutalistColors.ObsidianBg else BrutalistColors.TungstenMute
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(BrutalistColors.SteelElevated)
                    .border(1.dp, BrutalistColors.HairlineBorder, RoundedCornerShape(10.dp))
                    .clickable {
                        LocaleController.setLanguage(if (currentLang == "ru") "en" else "ru")
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (currentLang == "ru") "RU" else "EN",
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = BrutalistColors.BoneInk
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(BrutalistColors.SignalSoft)
                    .border(1.dp, BrutalistColors.SignalAccent.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = stringResource(R.string.action_settings),
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = BrutalistColors.SignalAccent
                )
            }
        }
    }
}

@Composable
private fun BottomDeckNav(
    activeRoute: DeckRoute,
    onSelect: (DeckRoute) -> Unit
) {
    val navScroll = rememberScrollState()
    val items = listOf(
        DeckRoute.HOME to stringResource(R.string.nav_home),
        DeckRoute.TUNER to stringResource(R.string.nav_tuner),
        DeckRoute.MONITOR to stringResource(R.string.nav_monitor),
        DeckRoute.STORAGE to stringResource(R.string.nav_storage),
        DeckRoute.APPS to stringResource(R.string.nav_apps),
        DeckRoute.HARDWARE to stringResource(R.string.nav_hardware),
        DeckRoute.PRIVACY to stringResource(R.string.nav_privacy),
        DeckRoute.BENCHMARK to stringResource(R.string.nav_bench)
    )

    val activeIndex = items.indexOfFirst { it.first == activeRoute }.coerceAtLeast(0)
    LaunchedEffect(activeIndex) {
        val targetScroll = (activeIndex * 180 - 160).coerceAtLeast(0)
        navScroll.animateScrollTo(targetScroll)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(BrutalistColors.CarbonSurface)
            .horizontalScroll(navScroll)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items.forEach { (route, label) ->
            val selected = route == activeRoute
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (selected) BrutalistColors.SignalAccent.copy(alpha = 0.18f)
                        else BrutalistColors.SteelElevated.copy(alpha = 0.5f)
                    )
                    .border(
                        1.dp,
                        if (selected) BrutalistColors.SignalAccent else BrutalistColors.HairlineBorder,
                        RoundedCornerShape(12.dp)
                    )
                    .clickable { onSelect(route) }
                    .padding(horizontal = 15.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 13.sp,
                    color = if (selected) BrutalistColors.SignalAccent else BrutalistColors.TungstenMute
                )
            }
        }
    }
}
