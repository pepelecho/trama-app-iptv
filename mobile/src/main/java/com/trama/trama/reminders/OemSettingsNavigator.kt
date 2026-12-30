package com.trama.trama.reminders

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri

object OemSettingsNavigator {

    fun resolveAutostartIntent(context: Context): Intent? {
        val candidates = when (DeviceManufacturer.profile()) {
            OemProfile.XIAOMI -> xiaomiIntents()
            OemProfile.HUAWEI -> huaweiIntents()
            OemProfile.OPPO -> oppoIntents()
            OemProfile.VIVO -> vivoIntents()
            OemProfile.SAMSUNG -> samsungIntents()
            OemProfile.GENERIC -> emptyList()
        }

        for (intent in candidates) {
            if (intent.resolveActivity(context.packageManager) != null) return intent
        }
        return appDetailsIntent(context).takeIf {
            it.resolveActivity(context.packageManager) != null
        }
    }

    fun resolveExactAlarmIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
            data = "package:${context.packageName}".toUri()
        }
        return intent.takeIf { it.resolveActivity(context.packageManager) != null }
    }

    private fun xiaomiIntents(): List<Intent> = listOf(
        componentIntent(
            "com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity"
        ),
        actionIntent("miui.intent.action.OP_AUTO_START", "com.miui.securitycenter"),
        actionIntent("miui.intent.action.POWER_HIDE_MODE_APP_LIST", "com.miui.powerkeeper")
    )

    private fun huaweiIntents(): List<Intent> = listOf(
        componentIntent(
            "com.huawei.systemmanager",
            "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
        ),
        componentIntent(
            "com.huawei.systemmanager",
            "com.huawei.systemmanager.optimize.process.ProtectActivity"
        ),
        componentIntent(
            "com.hihonor.systemmanager",
            "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
        )
    )

    private fun oppoIntents(): List<Intent> = listOf(
        componentIntent(
            "com.coloros.safecenter",
            "com.coloros.safecenter.permission.startup.StartupAppListActivity"
        ),
        componentIntent(
            "com.oppo.safe",
            "com.oppo.safe.permission.startup.StartupAppListActivity"
        ),
        componentIntent(
            "com.coloros.safecenter",
            "com.coloros.safecenter.startupapp.StartupAppListActivity"
        ),
        componentIntent(
            "com.oneplus.security",
            "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"
        )
    )

    private fun vivoIntents(): List<Intent> = listOf(
        componentIntent(
            "com.vivo.permissionmanager",
            "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
        ),
        componentIntent(
            "com.iqoo.secure",
            "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"
        ),
        componentIntent(
            "com.vivo.permissionmanager",
            "com.vivo.permissionmanager.activity.PurviewTabActivity"
        )
    )

    private fun samsungIntents(): List<Intent> = listOf(
        componentIntent(
            "com.samsung.android.lool",
            "com.samsung.android.sm.ui.battery.BatteryActivity"
        ),
        componentIntent(
            "com.samsung.android.lool",
            "com.samsung.android.sm.battery.ui.usage.CheckableAppListActivity"
        )
    )

    private fun componentIntent(packageName: String, className: String): Intent =
        Intent().setComponent(ComponentName(packageName, className))

    private fun actionIntent(action: String, packageName: String): Intent =
        Intent(action).setPackage(packageName)

    private fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }

}
