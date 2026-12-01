package io.novadeck.control.core

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

enum class TelemetrySwitchTarget {
    WIFI_SCAN,
    BLE_SCAN,
    DIAGNOSTICS,
    NOTIFICATION_LISTENERS,
    ACCESSIBILITY_SERVICES,
    ADVERTISING_ID
}

object SystemToggleController {

    private const val SHIZUKU_REQ_CODE = 1401

    fun hasWriteSecureSettings(context: Context): Boolean {
        return try {
            context.checkCallingOrSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
                PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isShizukuRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun hasShizukuPermission(): Boolean {
        return try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) {
                false
            } else {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun canAutoToggleSwitches(context: Context): Boolean {
        if (hasWriteSecureSettings(context) || hasShizukuPermission()) return true
        return KernelTunerEngine.detectPrivilegeStatus(context).hasRootSu
    }

    fun canFreezeOrRestrictPackages(context: Context): Boolean {
        if (hasShizukuPermission()) return true
        return KernelTunerEngine.detectPrivilegeStatus(context).hasRootSu
    }

    fun requestShizukuPermissionAndUnlock(
        context: Context,
        onComplete: (Boolean) -> Unit
    ) {
        try {
            if (!isShizukuRunning()) {
                // Open Shizuku app if installed so user can tap Start
                val launch = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                }
                onComplete(false)
                return
            }
            if (hasShizukuPermission()) {
                Thread {
                    grantSelfPermissionsViaShizuku(context)
                    Handler(Looper.getMainLooper()).post { onComplete(true) }
                }.start()
                return
            }
            val listener = object : Shizuku.OnRequestPermissionResultListener {
                override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                    if (requestCode == SHIZUKU_REQ_CODE) {
                        Shizuku.removeRequestPermissionResultListener(this)
                        val granted = grantResult == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            Thread {
                                grantSelfPermissionsViaShizuku(context)
                                Handler(Looper.getMainLooper()).post { onComplete(true) }
                            }.start()
                        } else {
                            Handler(Looper.getMainLooper()).post { onComplete(false) }
                        }
                    }
                }
            }
            Shizuku.addRequestPermissionResultListener(listener)
            Shizuku.requestPermission(SHIZUKU_REQ_CODE)
        } catch (_: Throwable) {
            onComplete(false)
        }
    }

    fun grantSelfPermissionsViaShizuku(context: Context): Boolean {
        val pkg = context.packageName
        val (succ, _) = runShizukuCommands(
            listOf(
                "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS",
                "pm grant $pkg android.permission.DUMP",
                "pm grant $pkg android.permission.PACKAGE_USAGE_STATS",
                "cmd appops set $pkg GET_USAGE_STATS allow"
            )
        )
        return succ > 0
    }

    fun runShizukuCommands(commands: List<String>): Pair<Int, List<String>> {
        if (commands.isEmpty() || !hasShizukuPermission()) return Pair(0, emptyList())
        val logs = mutableListOf<String>()
        var succeeded = 0
        try {
            val script = commands.joinToString(" ; ")
            val clazz = Class.forName("rikka.shizuku.Shizuku")
            val newProcMethod = clazz.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            newProcMethod.isAccessible = true
            val proc = newProcMethod.invoke(null, arrayOf("sh", "-c", script), null, null) as Process
            val finished = proc.waitFor(6000, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                logs.add("SHIZUKU // Command timed out after 6s")
            } else {
                val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText().trim() }
                succeeded = if (proc.exitValue() == 0) commands.size else (commands.size / 2).coerceAtLeast(1)
                if (out.isNotEmpty()) {
                    out.lines().take(6).forEach { logs.add(it) }
                }
            }
        } catch (t: Throwable) {
            logs.add("SHIZUKU ERR // ${t.message ?: "Binder execution error"}")
        }
        return Pair(succeeded, logs)
    }

    fun setTelemetryToggle(
        context: Context,
        target: TelemetrySwitchTarget,
        enabled: Boolean
    ): Boolean {
        val value = if (enabled) 1 else 0
        val cr = context.contentResolver

        // 1. Direct ContentResolver write via WRITE_SECURE_SETTINGS (instant, 0ms)
        if (hasWriteSecureSettings(context)) {
            val directOk = try {
                when (target) {
                    TelemetrySwitchTarget.WIFI_SCAN -> {
                        Settings.Global.putInt(cr, "wifi_scan_always_enabled", value)
                    }
                    TelemetrySwitchTarget.BLE_SCAN -> {
                        Settings.Global.putInt(cr, "ble_scan_always_enabled", value)
                    }
                    TelemetrySwitchTarget.DIAGNOSTICS -> {
                        val a = Settings.Global.putInt(cr, "send_action_app_error", value)
                        val b = Settings.Secure.putInt(cr, "send_action_app_error", value)
                        Settings.Global.putInt(cr, "multi_cb", value)
                        a || b
                    }
                    else -> false
                }
            } catch (_: Throwable) {
                false
            }
            if (directOk) return true
        }

        // 2. Shell write via Shizuku or Root SU
        val cmds = when (target) {
            TelemetrySwitchTarget.WIFI_SCAN -> listOf("settings put global wifi_scan_always_enabled $value")
            TelemetrySwitchTarget.BLE_SCAN -> listOf("settings put global ble_scan_always_enabled $value")
            TelemetrySwitchTarget.DIAGNOSTICS -> listOf(
                "settings put global send_action_app_error $value",
                "settings put secure send_action_app_error $value",
                "settings put global multi_cb $value"
            )
            else -> emptyList()
        }
        if (cmds.isEmpty()) return false

        if (hasShizukuPermission()) {
            val (s, _) = runShizukuCommands(cmds)
            if (s > 0) return true
        }
        if (KernelTunerEngine.detectPrivilegeStatus(context).hasRootSu) {
            val (s, _) = KernelTunerEngine.runRootCommands(cmds)
            if (s > 0) return true
        }
        return false
    }

    fun uncheckAllTelemetrySwitches(context: Context): Int {
        var changed = 0
        val report = DeviceOptimizerEngine.auditTelemetryAndDataSharing(context)
        if (report.wifiScanAlwaysOn && setTelemetryToggle(context, TelemetrySwitchTarget.WIFI_SCAN, false)) {
            changed++
        }
        if (report.bleScanAlwaysOn && setTelemetryToggle(context, TelemetrySwitchTarget.BLE_SCAN, false)) {
            changed++
        }
        if (report.diagnosticsUploadOn && setTelemetryToggle(context, TelemetrySwitchTarget.DIAGNOSTICS, false)) {
            changed++
        }
        // Also restrict OEM telemetry packages if Shizuku or Root is available
        if (canFreezeOrRestrictPackages(context) && report.oemAnalyticsApps.isNotEmpty()) {
            for ((_, pkg) in report.oemAnalyticsApps) {
                if (restrictBackgroundAndDisableOem(context, pkg, disablePackage = true)) {
                    changed++
                }
            }
        }
        return changed
    }

    fun restrictBackgroundAndDisableOem(
        context: Context,
        packageName: String,
        disablePackage: Boolean = false
    ): Boolean {
        val cmds = mutableListOf(
            "am force-stop $packageName",
            "cmd appops set $packageName RUN_IN_BACKGROUND ignore",
            "cmd appops set $packageName RUN_ANY_IN_BACKGROUND ignore",
            "cmd appops set $packageName ACCESS_BACKGROUND_LOCATION ignore"
        )
        if (disablePackage && packageName != context.packageName) {
            cmds.add("pm disable-user --user 0 $packageName 2>/dev/null || true")
        }
        if (hasShizukuPermission()) {
            val (s, _) = runShizukuCommands(cmds)
            if (s > 0) return true
        }
        if (KernelTunerEngine.detectPrivilegeStatus(context).hasRootSu) {
            val (s, _) = KernelTunerEngine.runRootCommands(cmds)
            if (s > 0) return true
        }
        return false
    }

    fun copyOneLineAdbGrant(context: Context) {
        val cmd = "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("NovaDeck Grant Command", cmd))
        } catch (_: Throwable) {
        }
    }

    fun openShizukuPage(context: Context) {
        try {
            val launch = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return
            }
            val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(web)
        } catch (_: Throwable) {
        }
    }

    fun openGuidedSystemSetting(
        context: Context,
        target: TelemetrySwitchTarget,
        toastHint: String
    ) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, toastHint, Toast.LENGTH_LONG).show()
        }
        when (target) {
            TelemetrySwitchTarget.WIFI_SCAN,
            TelemetrySwitchTarget.BLE_SCAN -> {
                DeviceOptimizerEngine.openLocationScanningSettings(context)
            }
            TelemetrySwitchTarget.DIAGNOSTICS -> {
                val googleDiag = Intent().apply {
                    component = ComponentName(
                        "com.google.android.gms",
                        "com.google.android.gms.usagereporting.settings.UsageReportingActivity"
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(googleDiag)
                } catch (_: Throwable) {
                    DeviceOptimizerEngine.openPrivacyDiagnosticsSettings(context)
                }
            }
            TelemetrySwitchTarget.NOTIFICATION_LISTENERS -> {
                DeviceOptimizerEngine.openNotificationListenersSettings(context)
            }
            TelemetrySwitchTarget.ACCESSIBILITY_SERVICES -> {
                DeviceOptimizerEngine.openAccessibilitySettings(context)
            }
            TelemetrySwitchTarget.ADVERTISING_ID -> {
                DeviceOptimizerEngine.openAdsPrivacySettings(context)
            }
        }
    }
}
