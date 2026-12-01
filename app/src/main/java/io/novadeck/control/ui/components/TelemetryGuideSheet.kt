package io.novadeck.control.ui.components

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.novadeck.control.R
import io.novadeck.control.core.SystemToggleController
import io.novadeck.control.core.TelemetrySwitchTarget
import io.novadeck.control.ui.theme.BrutalistColors
import io.novadeck.control.ui.theme.DeckType

@Composable
fun TelemetryGuideSheet(
    target: TelemetrySwitchTarget,
    onAutoUnlockedAndApplied: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var copiedAdb by remember { mutableStateOf(false) }
    var requestingShizuku by remember { mutableStateOf(false) }
    val shizukuRunning = remember { SystemToggleController.isShizukuRunning() }
    val shizukuInstalled = remember { SystemToggleController.isShizukuInstalled(context) }

    val (sheetTitle, stepHint, toastHint) = when (target) {
        TelemetrySwitchTarget.WIFI_SCAN -> Triple(
            stringResource(R.string.priv_tel_wifi_scan),
            stringResource(R.string.guide_steps_wifi_scan),
            stringResource(R.string.guide_toast_wifi_scan)
        )
        TelemetrySwitchTarget.BLE_SCAN -> Triple(
            stringResource(R.string.priv_tel_ble_scan),
            stringResource(R.string.guide_steps_ble_scan),
            stringResource(R.string.guide_toast_ble_scan)
        )
        TelemetrySwitchTarget.DIAGNOSTICS -> Triple(
            stringResource(R.string.priv_tel_diag),
            stringResource(R.string.guide_steps_diag),
            stringResource(R.string.guide_toast_diag)
        )
        TelemetrySwitchTarget.NOTIFICATION_LISTENERS -> Triple(
            stringResource(R.string.priv_tel_notif),
            stringResource(R.string.guide_steps_notif),
            stringResource(R.string.guide_toast_notif)
        )
        TelemetrySwitchTarget.ACCESSIBILITY_SERVICES -> Triple(
            stringResource(R.string.priv_tel_a11y),
            stringResource(R.string.guide_steps_a11y),
            stringResource(R.string.guide_toast_a11y)
        )
        TelemetrySwitchTarget.ADVERTISING_ID -> Triple(
            stringResource(R.string.priv_tel_adid),
            stringResource(R.string.guide_steps_adid),
            stringResource(R.string.guide_toast_adid)
        )
    }

    val supportsAutoWrite = target == TelemetrySwitchTarget.WIFI_SCAN ||
        target == TelemetrySwitchTarget.BLE_SCAN ||
        target == TelemetrySwitchTarget.DIAGNOSTICS

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BrutalistColors.ObsidianBg.copy(alpha = 0.84f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        DeckPanel(
            title = sheetTitle,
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
                DeckChip(
                    text = stringResource(R.string.action_close),
                    selected = false,
                    onClick = onDismiss
                )
            }
        ) {
            if (supportsAutoWrite) {
                Text(
                    text = stringResource(R.string.guide_why_subtitle),
                    style = DeckType.Body
                )
                Spacer(modifier = Modifier.height(14.dp))

                // Option 1: Unlock automatic in-app unchecking
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(BrutalistColors.SteelElevated)
                        .border(1.dp, BrutalistColors.SignalAccent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(BrutalistColors.StatusNominal)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.guide_auto_title),
                            style = DeckType.Label
                        )
                    }
                    Text(
                        text = stringResource(R.string.guide_auto_desc),
                        style = DeckType.Caption
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DeckButton(
                            text = when {
                                requestingShizuku -> "…"
                                shizukuRunning -> stringResource(R.string.guide_btn_shizuku_allow)
                                shizukuInstalled -> stringResource(R.string.guide_btn_shizuku_open)
                                else -> stringResource(R.string.guide_btn_shizuku_get)
                            },
                            primary = shizukuRunning,
                            onClick = {
                                if (shizukuRunning) {
                                    requestingShizuku = true
                                    SystemToggleController.requestShizukuPermissionAndUnlock(context) { ok ->
                                        requestingShizuku = false
                                        if (ok) {
                                            SystemToggleController.setTelemetryToggle(context, target, false)
                                            onAutoUnlockedAndApplied()
                                        }
                                    }
                                } else {
                                    SystemToggleController.openShizukuPage(context)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        DeckButton(
                            text = if (copiedAdb) stringResource(R.string.guide_btn_adb_copied) else stringResource(R.string.guide_btn_adb_copy),
                            onClick = {
                                SystemToggleController.copyOneLineAdbGrant(context)
                                copiedAdb = true
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            // Option 2: Step-by-step manual guide + direct jump
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(BrutalistColors.ObsidianBg)
                    .border(1.dp, BrutalistColors.HairlineBorder, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.guide_manual_title),
                    style = DeckType.Label
                )
                Text(
                    text = stepHint,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = BrutalistColors.BoneInk
                )
                DeckButton(
                    text = stringResource(R.string.guide_btn_open_settings),
                    primary = true,
                    onClick = {
                        SystemToggleController.openGuidedSystemSetting(context, target, toastHint)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
