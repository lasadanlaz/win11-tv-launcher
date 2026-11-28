package com.win11tv.launcher

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.win11tv.launcher.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var pinnedAdapter: AppGridAdapter
    private lateinit var taskbarAdapter: TaskbarAppAdapter
    private lateinit var prefs: LauncherPrefs
    private var movingAppKey: String? = null
    private var movingFromTaskbar: Boolean = false
    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            clockHandler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = LauncherPrefs(this)

        setupTaskbar()
        setupStartMenu()
        loadApps()
        updateClock()
    }

    override fun onResume() {
        super.onResume()
        clockHandler.removeCallbacks(clockTick)
        clockHandler.post(clockTick)
        loadApps()
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockTick)
    }

    private fun setupTaskbar() {
        binding.startButton.setOnClickListener { toggleStartMenu() }
        binding.startButton.onFocusChangeListener = focusScale(1.25f)
        binding.searchButton.setOnClickListener { openSearch() }
        binding.searchButton.onFocusChangeListener = focusScale(1.1f)
        binding.settingsButton.setOnClickListener { openSettings() }
        binding.settingsButton.onFocusChangeListener = focusScale(1.1f)

        taskbarAdapter = TaskbarAppAdapter(
            emptyList(),
            onClick = { AppRepository.launch(this, it) },
            onLongClick = { showTaskbarAppOptions(it); true }
        )
        binding.taskbarApps.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.taskbarApps.adapter = taskbarAdapter
    }

    private fun setupStartMenu() {
        pinnedAdapter = AppGridAdapter(
            emptyList(),
            onClick = { hideStartMenu(); AppRepository.launch(this, it) },
            onLongClick = { showAppOptions(it); true }
        )
        binding.pinnedApps.layoutManager = GridLayoutManager(this, 6)
        binding.pinnedApps.adapter = pinnedAdapter

        binding.powerButton.setOnClickListener { showPowerOptions() }
        binding.powerButton.onFocusChangeListener = focusScale(1.1f)
        binding.userButton.setOnClickListener { openSettings() }
        binding.userButton.onFocusChangeListener = focusScale(1.05f)
        binding.startMenuOverlay.setOnClickListener { hideStartMenu() }
        binding.startMenuCard.setOnClickListener { /* consume */ }
        binding.searchBox.setOnClickListener { openSearch() }
    }

    private fun loadApps() {
        val all = AppRepository.loadAllApps(this).map { applyIconOverride(it) }
        val byKey = all.associateBy { prefs.appKey(it) }
        prefs.ensurePinnedDefaults(all.map { prefs.appKey(it) })

        val pinnedKeys = prefs.getPinned().filter { byKey.containsKey(it) }
        val pinnedSet = pinnedKeys.toSet()
        val pinnedApps = pinnedKeys.mapNotNull { byKey[it] }
        val otherApps = all.filter { !pinnedSet.contains(prefs.appKey(it)) }
        val ordered = pinnedApps + otherApps

        val taskbarApps = pinnedApps.filter { !prefs.isHidden(prefs.appKey(it)) }.take(8)

        pinnedAdapter.update(ordered)
        taskbarAdapter.update(taskbarApps)
        binding.pinnedEmpty.visibility = if (ordered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun applyIconOverride(app: AppItem): AppItem {
        val key = prefs.appKey(app)
        val override = prefs.getIconOverride(key) ?: return app
        val resId = when (override) {
            "blue" -> R.drawable.ic_tile_blue
            "green" -> R.drawable.ic_tile_green
            "orange" -> R.drawable.ic_tile_orange
            "purple" -> R.drawable.ic_tile_purple
            "red" -> R.drawable.ic_tile_red
            else -> return app
        }
        val drawable = androidx.core.content.ContextCompat.getDrawable(this, resId) ?: return app
        return app.copy(icon = drawable)
    }

    private fun showAppOptions(app: AppItem) {
        val key = prefs.appKey(app)
        val isPinned = prefs.isPinned(key)
        val options = mutableListOf<AppOptionsDialog.Option>()

        options += AppOptionsDialog.Option("Info app") { openAppInfo(app) }
        options += AppOptionsDialog.Option(if (isPinned) "Unpin" else "Pin") {
            prefs.togglePin(key)
            loadApps()
        }
        options += AppOptionsDialog.Option("Uninstall") { uninstallApp(app) }
        options += AppOptionsDialog.Option("Close") { }

        AppOptionsDialog.show(this, app.label, options)
    }

    private fun showTaskbarAppOptions(app: AppItem) {
        val options = mutableListOf<AppOptionsDialog.Option>()

        options += AppOptionsDialog.Option("Move") { enterMoveMode(app, fromTaskbar = true) }
        options += AppOptionsDialog.Option("Ganti icon") { showIconPicker(app) }
        options += AppOptionsDialog.Option("Close") { }

        AppOptionsDialog.show(this, app.label, options)
    }

    private fun openAppInfo(app: AppItem) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = android.net.Uri.parse("package:${app.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, "Tidak bisa membuka info app", Toast.LENGTH_SHORT).show()
        }
    }

    private fun enterMoveMode(app: AppItem, fromTaskbar: Boolean = false) {
        val key = prefs.appKey(app)
        if (!prefs.isPinned(key)) {
            Toast.makeText(this, "Pin app dulu untuk bisa dipindah", Toast.LENGTH_SHORT).show()
            return
        }
        movingAppKey = key
        movingFromTaskbar = fromTaskbar
        Toast.makeText(this, "Mode pindah: Kiri/Kanan geser, OK/Back selesai", Toast.LENGTH_SHORT).show()
        if (!fromTaskbar && binding.startMenuOverlay.visibility != View.VISIBLE) {
            showStartMenu()
        }
        binding.root.post { focusMovingApp(key) }
    }

    private fun exitMoveMode() {
        if (movingAppKey == null) return
        movingAppKey = null
        movingFromTaskbar = false
        Toast.makeText(this, "Posisi app disimpan", Toast.LENGTH_SHORT).show()
    }

    private fun focusMovingApp(key: String) {
        if (movingFromTaskbar) {
            val taskbarKeys = prefs.getPinned().filter { !prefs.isHidden(it) }.take(8)
            val idx = taskbarKeys.indexOf(key)
            if (idx >= 0) {
                binding.taskbarApps.scrollToPosition(idx)
                binding.taskbarApps.post {
                    binding.taskbarApps.findViewHolderForAdapterPosition(idx)?.itemView?.requestFocus()
                }
                return
            }
        }
        val pinnedKeys = prefs.getPinned()
        val idx = pinnedKeys.indexOf(key)
        if (idx >= 0) {
            binding.pinnedApps.scrollToPosition(idx)
            binding.pinnedApps.post {
                binding.pinnedApps.findViewHolderForAdapterPosition(idx)?.itemView?.requestFocus()
            }
        }
    }

    private fun showIconPicker(app: AppItem) {
        val key = prefs.appKey(app)
        val labels = listOf("Default", "Biru", "Hijau", "Oranye", "Ungu", "Merah")
        val values = listOf<String?>(null, "blue", "green", "orange", "purple", "red")
        val options = labels.mapIndexed { index, label ->
            AppOptionsDialog.Option(label) {
                prefs.setIconOverride(key, values[index])
                loadApps()
            }
        }
        AppOptionsDialog.show(this, "Ubah icon: ${app.label}", options)
    }

    private fun uninstallApp(app: AppItem) {
        val intent = Intent(Intent.ACTION_DELETE).apply {
            data = android.net.Uri.parse("package:${app.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, "Tidak bisa uninstall ${app.label}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleStartMenu() {
        if (binding.startMenuOverlay.visibility == View.VISIBLE) hideStartMenu() else showStartMenu()
    }

    private fun showStartMenu() {
        binding.startMenuOverlay.visibility = View.VISIBLE
        val overlayLoc = IntArray(2)
        val startLoc = IntArray(2)
        val appsLoc = IntArray(2)
        binding.startMenuOverlay.getLocationOnScreen(overlayLoc)
        binding.startButton.getLocationOnScreen(startLoc)
        binding.taskbarApps.getLocationOnScreen(appsLoc)
        val left = (startLoc[0] - overlayLoc[0]).coerceAtLeast(0)
        val right = (appsLoc[0] - overlayLoc[0] + binding.taskbarApps.width).coerceAtLeast(left + 300)
        val cardWidth = (right - left).coerceAtLeast(300)
        val density = resources.displayMetrics.density
        val overlayH = if (binding.startMenuOverlay.height > 0) binding.startMenuOverlay.height else resources.displayMetrics.heightPixels
        val bottomMargin = (84 * density).toInt()
        val topMargin = (24 * density).toInt()
        val maxCardH = (overlayH - bottomMargin - topMargin).coerceAtLeast((320 * density).toInt())
        val lp = binding.startMenuCard.layoutParams as android.widget.FrameLayout.LayoutParams
        lp.marginStart = left
        lp.width = cardWidth
        lp.height = maxCardH
        lp.gravity = android.view.Gravity.BOTTOM or android.view.Gravity.START
        binding.startMenuCard.layoutParams = lp

        val cardPadding = (48 * density).toInt()
        val cellWidth = (72 * density).toInt()
        val span = ((cardWidth - cardPadding) / cellWidth).coerceAtLeast(2)
        (binding.pinnedApps.layoutManager as? GridLayoutManager)?.spanCount = span

        binding.startMenuCard.alpha = 0f
        binding.startMenuCard.translationY = 40f
        binding.startMenuCard.animate().alpha(1f).translationY(0f).setDuration(180).start()
        binding.startMenuCard.post {
            val first = binding.pinnedApps.layoutManager?.findViewByPosition(0)
                ?: binding.pinnedApps.getChildAt(0)
            (first ?: binding.searchBox).requestFocus()
        }
    }

    private fun hideStartMenu() {
        if (binding.startMenuOverlay.visibility != View.VISIBLE) return
        movingAppKey = null
        movingFromTaskbar = false
        binding.startMenuCard.animate().alpha(0f).translationY(40f).setDuration(140).withEndAction {
            binding.startMenuOverlay.visibility = View.GONE
            binding.startButton.requestFocus()
        }.start()
    }

    private fun updateClock() {
        val now = Date()
        binding.clockTime.text = SimpleDateFormat("h:mm a", Locale.getDefault()).format(now)
        binding.clockDate.text = SimpleDateFormat("dd/MM/yy", Locale.getDefault()).format(now)
    }

    private fun openSearch() {
        val intents = listOf(
            Intent(Intent.ACTION_ASSIST),
            Intent(Intent.ACTION_SEARCH),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intent.resolveActivity(packageManager) != null) {
                runCatching { startActivity(intent) }
                return
            }
        }
        Toast.makeText(this, "Search not available", Toast.LENGTH_SHORT).show()
    }

    private fun openSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun showPowerOptions() {
        val options = listOf(
            AppOptionsDialog.Option("Shutdown") { doShutdown() },
            AppOptionsDialog.Option("Reboot") { doReboot() },
            AppOptionsDialog.Option("Sleep") { doSleep() },
            AppOptionsDialog.Option("Clear app recent & cache") { clearRecentAndCache() },
            AppOptionsDialog.Option("Settings") { openSettings() },
            AppOptionsDialog.Option("Close") { hideStartMenu() }
        )
        AppOptionsDialog.show(this, "Power & Options", options)
    }

    private fun doShutdown() {
        val intents = listOf(
            Intent("android.intent.action.ACTION_REQUEST_SHUTDOWN").putExtra("android.intent.extra.KEY_CONFIRM", false),
            Intent("com.android.internal.intent.action.REQUEST_SHUTDOWN").putExtra("android.intent.extra.KEY_CONFIRM", false)
        )
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = runCatching { startActivity(intent) }.isSuccess
            if (ok) return
        }
        runShell("reboot -p", "svc power shutdown")
    }

    private fun doReboot() {
        val intent = Intent(Intent.ACTION_REBOOT).apply {
            putExtra("nowait", 1)
            putExtra("interval", 1)
            putExtra("window", 0)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val ok = runCatching { startActivity(intent) }.isSuccess
        if (ok) return
        runShell("reboot", "svc power reboot")
    }

    private fun doSleep() {
        val ok = runCatching {
            val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
            val method = pm.javaClass.getMethod("goToSleep", Long::class.javaPrimitiveType)
            method.invoke(pm, System.currentTimeMillis())
        }.isSuccess
        if (ok) return
        runShell("input keyevent KEYCODE_SLEEP", "input keyevent 223")
    }

    private fun clearRecentAndCache() {
        runCatching {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val tasks = am.appTasks
            for (task in tasks) {
                runCatching { task.finishAndRemoveTask() }
            }
        }
        runShell("pm trim-caches 999999999999", "cmd activity remove-all-recent-tasks")
        runCatching {
            cacheDir.deleteRecursively()
            externalCacheDir?.deleteRecursively()
        }
        Toast.makeText(this, "Recent & cache dibersihkan", Toast.LENGTH_SHORT).show()
    }

    private fun runShell(vararg commands: String) {
        commands.forEach { cmd ->
            val ok = runCatching {
                Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor() == 0
            }.getOrDefault(false)
            if (ok) return
        }
        commands.forEach { cmd ->
            val ok = runCatching {
                Runtime.getRuntime().exec(cmd).waitFor() == 0
            }.getOrDefault(false)
            if (ok) return
        }
    }

    private fun focusScale(scale: Float) = View.OnFocusChangeListener { v, hasFocus ->
        v.animate().scaleX(if (hasFocus) scale else 1f)
            .scaleY(if (hasFocus) scale else 1f)
            .setDuration(120).start()
        v.isSelected = hasFocus
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val moveKey = movingAppKey
        if (moveKey != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    prefs.movePinned(moveKey, -1); loadApps(); focusMovingApp(moveKey); return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    prefs.movePinned(moveKey, 1); loadApps(); focusMovingApp(moveKey); return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    exitMoveMode(); return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    exitMoveMode(); return true
                }
            }
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && binding.startMenuOverlay.visibility == View.VISIBLE) {
            hideStartMenu()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_META_LEFT) {
            toggleStartMenu()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onBackPressed() {
        if (movingAppKey != null) {
            exitMoveMode()
            return
        }
        if (binding.startMenuOverlay.visibility == View.VISIBLE) {
            hideStartMenu()
        }
        // Launcher: do not leave home.
    }
}
