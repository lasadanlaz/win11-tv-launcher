package com.win11tv.launcher

import android.content.Context
import org.json.JSONArray

class LauncherPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("launcher_prefs", Context.MODE_PRIVATE)

    fun appKey(pkg: String, act: String) = "$pkg/$act"
    fun appKey(app: AppItem) = appKey(app.packageName, app.activityName)

    fun getPinned(): MutableList<String> = getStringList("pinned_apps")
    fun setPinned(list: List<String>) = putStringList("pinned_apps", list)

    fun getHidden(): MutableSet<String> = prefs.getStringSet("hidden_apps", emptySet())?.toMutableSet() ?: mutableSetOf()
    fun setHidden(set: Set<String>) { prefs.edit().putStringSet("hidden_apps", set.toSet()).apply() }

    fun getOrder(): MutableList<String> = getStringList("app_order")
    fun setOrder(list: List<String>) = putStringList("app_order", list)

    fun getIconOverride(key: String): String? = prefs.getString("icon_$key", null)
    fun setIconOverride(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove("icon_$key") else putString("icon_$key", value) }.apply()
    }

    fun getUserName(): String = prefs.getString("user_name", "TV User") ?: "TV User"
    fun setUserName(name: String) { prefs.edit().putString("user_name", name).apply() }

    fun getUserIconPath(): String? = prefs.getString("user_icon_path", null)
    fun setUserIconPath(path: String?) {
        prefs.edit().apply { if (path == null) remove("user_icon_path") else putString("user_icon_path", path) }.apply()
    }

    fun isSystemWallpaperApplied(): Boolean = prefs.getBoolean("sys_wallpaper_v3", false)
    fun setSystemWallpaperApplied(value: Boolean) { prefs.edit().putBoolean("sys_wallpaper_v3", value).apply() }

    fun isPinned(key: String) = getPinned().contains(key)
    fun isHidden(key: String) = getHidden().contains(key)

    fun togglePin(key: String) {
        val list = getPinned()
        if (list.contains(key)) list.remove(key) else list.add(key)
        setPinned(list)
    }

    fun toggleHidden(key: String) {
        val set = getHidden()
        if (set.contains(key)) set.remove(key) else set.add(key)
        setHidden(set)
    }

    fun movePinned(key: String, delta: Int) {
        val list = getPinned()
        val idx = list.indexOf(key)
        if (idx < 0) return
        val newIdx = (idx + delta).coerceIn(0, list.size - 1)
        if (newIdx == idx) return
        list.removeAt(idx)
        list.add(newIdx, key)
        setPinned(list)
    }

    fun ensurePinnedDefaults(allKeys: List<String>) {
        if (prefs.contains("pinned_apps")) return
        val preferred = listOf(
            "com.uwu.animex.tv/com.uwu.animex.MainActivity",
            "bin.mt.plus.canary/bin.mt.plus.MainLightIcon",
            "com.android.vending/com.google.android.finsky.tvmainactivity.TvMainActivity",
            "com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity"
        )
        val pinned = preferred.filter { allKeys.contains(it) }
        setPinned(pinned)
    }

    fun getTaskbarPosition(): Int = prefs.getInt("taskbar_position", 70).coerceIn(0, 100)
    fun setTaskbarPosition(value: Int) { prefs.edit().putInt("taskbar_position", value.coerceIn(0, 100)).apply() }

    fun getRecentApps(): MutableList<String> = getStringList("recent_apps")
    fun recordRecentApp(key: String) {
        val pkg = key.substringBefore("/")
        val list = getRecentApps().filter { it != key }.toMutableList()
        list.add(0, key)
        while (list.size > 20) list.removeAt(list.size - 1)
        prefs.edit()
            .remove("recent_closed_$key")
            .remove("recent_closed_$pkg")
            .apply()
        setRecentApps(list)
    }
    fun removeRecentApp(key: String) {
        val pkg = key.substringBefore("/")
        val list = getRecentApps().filter { it != key }
        setRecentApps(list)
        prefs.edit()
            .putLong("recent_closed_$key", System.currentTimeMillis())
            .putLong("recent_closed_$pkg", System.currentTimeMillis())
            .apply()
    }

    fun clearRecentApps() {
        val now = System.currentTimeMillis()
        val edit = prefs.edit()
        getRecentApps().forEach { key ->
            edit.putLong("recent_closed_$key", now)
            edit.putLong("recent_closed_${key.substringBefore("/")}", now)
        }
        edit.putString("recent_apps", "[]")
        edit.apply()
    }
    fun isRecentClosed(key: String, withinMs: Long = 5000L): Boolean {
        val ts = prefs.getLong("recent_closed_$key", 0L)
        return ts > 0 && (System.currentTimeMillis() - ts) < withinMs
    }
    private fun setRecentApps(list: List<String>) = putStringList("recent_apps", list)

    private fun getStringList(key: String): MutableList<String> {
        val raw = prefs.getString(key, null) ?: return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { i -> arr.optString(i) }.filter { it.isNotBlank() }.toMutableList()
        }.getOrElse { mutableListOf() }
    }

    private fun putStringList(key: String, list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs.edit().putString(key, arr.toString()).apply()
    }
}
