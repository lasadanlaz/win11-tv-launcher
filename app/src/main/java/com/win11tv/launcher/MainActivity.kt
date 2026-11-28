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

        taskbarAdapter = TaskbarAppAdapter(emptyList()) { AppRepository.launch(this, it) }
        binding.taskbarApps.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.taskbarApps.adapter = taskbarAdapter
    }

    private fun setupStartMenu() {
        pinnedAdapter = AppGridAdapter(emptyList()) {
            hideStartMenu()
            AppRepository.launch(this, it)
        }
        binding.pinnedApps.layoutManager = GridLayoutManager(this, 6)
        binding.pinnedApps.adapter = pinnedAdapter

        recommendedAdapter = RecommendedAdapter(emptyList()) {
            hideStartMenu()
            AppRepository.launch(this, it)
        }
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
        val apps = AppRepository.loadAllApps(this)
        val pinned = apps.take(12)
        val taskbar = apps.take(5)
        val recommended = apps.drop(12).take(6).ifEmpty { apps.takeLast(minOf(6, apps.size)) }
        pinnedAdapter.update(pinned)
        taskbarAdapter.update(taskbar)
        recommendedAdapter.update(recommended)
        binding.pinnedEmpty.visibility = if (pinned.isEmpty()) View.VISIBLE else View.GONE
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
