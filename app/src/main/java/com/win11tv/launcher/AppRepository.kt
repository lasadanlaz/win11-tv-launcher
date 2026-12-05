package com.win11tv.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

object AppRepository {

    fun loadApps(context: Context, tvOnly: Boolean = false): List<AppItem> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(
                if (tvOnly) Intent.CATEGORY_LEANBACK_LAUNCHER
                else Intent.CATEGORY_LAUNCHER
            )
        }
        val resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        val myPkg = context.packageName

        return resolved
            .asSequence()
            .filter { it.activityInfo.packageName != myPkg }
            .map { ri ->
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty()
                AppItem(
                    label = label.ifEmpty { ri.activityInfo.packageName },
                    packageName = ri.activityInfo.packageName,
                    activityName = ri.activityInfo.name,
                    isTvApp = tvOnly
                )
            }
            .distinctBy { it.packageName + "/" + it.activityName }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun loadAllApps(context: Context): List<AppItem> {
        val tv = loadApps(context, tvOnly = true)
        val mobile = loadApps(context, tvOnly = false)
        val byPackage = linkedMapOf<String, AppItem>()

        // Prefer TV/Leanback activity when a package has multiple launcher entries.
        for (app in tv) {
            byPackage.putIfAbsent(app.packageName, app)
        }
        for (app in mobile) {
            byPackage.putIfAbsent(app.packageName, app)
        }

        return byPackage.values.sortedBy { it.label.lowercase() }
    }

    /** Memuat icon app sesuai permintaan (dipakai oleh [CircularIconFactory]). */
    fun loadIcon(context: Context, app: AppItem): android.graphics.drawable.Drawable? {
        if (app.iconOverrideRes != 0) {
            androidx.core.content.ContextCompat.getDrawable(context, app.iconOverrideRes)?.let { return it }
        }
        return runCatching {
            val pm = context.packageManager
            pm.getActivityIcon(android.content.ComponentName(app.packageName, app.activityName))
        }.recoverCatching {
            context.packageManager.getApplicationIcon(app.packageName)
        }.getOrNull()
    }

    fun launch(context: Context, app: AppItem) {
        val prefs = LauncherPrefs(context)
        prefs.recordRecentApp(prefs.appKey(app))
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(
                if (app.isTvApp) Intent.CATEGORY_LEANBACK_LAUNCHER
                else Intent.CATEGORY_LAUNCHER
            )
            setClassName(app.packageName, app.activityName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            val fallback = context.packageManager.getLaunchIntentForPackage(app.packageName)
            if (fallback != null) {
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(fallback) }
            }
        }
    }
}
