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
                    icon = ri.loadIcon(pm),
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
        val seen = tv.map { it.packageName + "/" + it.activityName }.toMutableSet()
        val merged = tv.toMutableList()
        for (app in mobile) {
            val key = app.packageName + "/" + app.activityName
            if (seen.add(key)) merged.add(app)
        }
        return merged.sortedBy { it.label.lowercase() }
    }

    fun launch(context: Context, app: AppItem) {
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
