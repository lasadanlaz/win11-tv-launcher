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
    private lateinit var recommendedAdapter: RecommendedAdapter
    private lateinit var prefs: LauncherPrefs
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
        binding.startButton.onFocusChangeListener = focusScale(1.1f)
        binding.searchButton.setOnClickListener { openSearch() }
        binding.searchButton.onFocusChangeListener = focusScale(1.1f)
        binding.allAppsTaskbar.setOnClickListener {
            startActivity(Intent(this, AllAppsActivity::class.java))
        }
        binding.allAppsTaskbar.onFocusChangeListener = focusScale(1.1f)
        binding.settingsButton.setOnClickListener { openSettings() }
        binding.settingsButton.onFocusChangeListener = focusScale(1.1f)

        taskbarAdapter = TaskbarAppAdapter(
            emptyList(),
            onClick = { AppRepository.launch(this, it) },
            onLongClick = { showAppOptions(it); true }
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

        recommendedAdapter = RecommendedAdapter(
            emptyList(),
            onClick = { hideStartMenu(); AppRepository.launch(this, it) },
            onLongClick = { showAppOptions(it); true }
        )
        binding.recommendedApps.layoutManager = GridLayoutManager(this, 2)
        binding.recommendedApps.adapter = recommendedAdapter

        binding.allAppsButton.setOnClickListener {
            hideStartMenu()
            startActivity(Intent(this, AllAppsActivity::class.java))
        }
        binding.allAppsButton.onFocusChangeListener = focusScale(1.03f)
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
        val visible = all.filter { !prefs.isHidden(prefs.appKey(it)) }
        val byKey = visible.associateBy { prefs.appKey(it) }
        prefs.ensurePinnedDefaults(visible.map { prefs.appKey(it) })

        val pinnedKeys = prefs.getPinned().filter { byKey.containsKey(it) }
        val pinned = pinnedKeys.mapNotNull { byKey[it] }
        val pinnedSet = pinnedKeys.toSet()
        val recommended = visible.filter { !pinnedSet.contains(prefs.appKey(it)) }.take(6)

        pinnedAdapter.update(pinned)
        taskbarAdapter.update(pinned.take(5))
        recommendedAdapter.update(recommended)
        binding.pinnedEmpty.visibility = if (pinned.isEmpty()) View.VISIBLE else View.GONE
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
        val isHidden = prefs.isHidden(key)
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        options += if (isPinned) "Unpin dari Start" else "Pin ke Start"
        actions += {
            prefs.togglePin(key)
            loadApps()
        }

        if (isPinned) {
            options += "Pindah kiri"
            actions += { prefs.movePinned(key, -1); loadApps() }
            options += "Pindah kanan"
            actions += { prefs.movePinned(key, 1); loadApps() }
        }

        options += "Ubah icon"
        actions += { showIconPicker(app) }

        options += if (isHidden) "Tampilkan app" else "Sembunyikan app"
        actions += { prefs.toggleHidden(key); loadApps() }

        options += "Uninstall"
        actions += { uninstallApp(app) }

        options += "Batal"
        actions += {}

        androidx.appcompat.app.AlertDialog.Builder(this, R.style.Theme_Win11TVLauncher_Dialog)
            .setTitle(app.label)
            .setItems(options.toTypedArray()) { _, which -> actions.getOrNull(which)?.invoke() }
            .show()
    }

    private fun showIconPicker(app: AppItem) {
        val key = prefs.appKey(app)
        val labels = arrayOf("Default", "Biru", "Hijau", "Oranye", "Ungu", "Merah")
        val values = arrayOf<String?>(null, "blue", "green", "orange", "purple", "red")
        androidx.appcompat.app.AlertDialog.Builder(this, R.style.Theme_Win11TVLauncher_Dialog)
            .setTitle("Ubah icon: ${app.label}")
            .setItems(labels) { _, which ->
                prefs.setIconOverride(key, values.getOrNull(which))
                loadApps()
            }
            .show()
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
        binding.startMenuCard.alpha = 0f
        binding.startMenuCard.translationY = 40f
        binding.startMenuCard.animate().alpha(1f).translationY(0f).setDuration(180).start()
        binding.startMenuCard.post { binding.searchBox.requestFocus() }
    }

    private fun hideStartMenu() {
        if (binding.startMenuOverlay.visibility != View.VISIBLE) return
        binding.startMenuCard.animate().alpha(0f).translationY(40f).setDuration(140).withEndAction {
            binding.startMenuOverlay.visibility = View.GONE
            binding.startButton.requestFocus()
        }.start()
    }

    private fun updateClock() {
        val now = Date()
        binding.clockTime.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        binding.clockDate.text = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(now)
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
        val options = arrayOf("Settings", "Device Settings", "Close Menu")
        androidx.appcompat.app.AlertDialog.Builder(this, R.style.Theme_Win11TVLauncher_Dialog)
            .setTitle("Power & Options")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openSettings()
                    1 -> runCatching {
                        startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    2 -> hideStartMenu()
                }
            }
            .show()
    }

    private fun focusScale(scale: Float) = View.OnFocusChangeListener { v, hasFocus ->
        v.animate().scaleX(if (hasFocus) scale else 1f)
            .scaleY(if (hasFocus) scale else 1f)
            .setDuration(120).start()
        v.isSelected = hasFocus
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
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
        if (binding.startMenuOverlay.visibility == View.VISIBLE) {
            hideStartMenu()
        }
        // Launcher: do not leave home.
    }
}
