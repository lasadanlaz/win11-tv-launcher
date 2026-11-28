package com.win11tv.launcher

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import com.win11tv.launcher.databinding.ActivityAllAppsBinding

class AllAppsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAllAppsBinding
    private lateinit var adapter: AppGridAdapter
    private lateinit var prefs: LauncherPrefs
    private var allApps: List<AppItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAllAppsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = LauncherPrefs(this)

        binding.backButton.setOnClickListener { finish() }
        binding.backButton.onFocusChangeListener = View.OnFocusChangeListener { v, hasFocus ->
            v.animate().scaleX(if (hasFocus) 1.1f else 1f)
                .scaleY(if (hasFocus) 1.1f else 1f).setDuration(120).start()
        }

        adapter = AppGridAdapter(
            emptyList(),
            onClick = { AppRepository.launch(this, it) },
            onLongClick = { showAppOptions(it); true }
        )
        binding.allAppsGrid.layoutManager = GridLayoutManager(this, 7)
        binding.allAppsGrid.adapter = adapter

        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        load()
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        allApps = AppRepository.loadAllApps(this).map { applyIconOverride(it) }
        filter(binding.searchInput.text?.toString().orEmpty())
    }

    private fun filter(query: String) {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) allApps else allApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
        adapter.update(filtered)
        binding.appCount.text = "${filtered.size} apps"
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
        val drawable = ContextCompat.getDrawable(this, resId) ?: return app
        return app.copy(icon = drawable)
    }

    private fun showAppOptions(app: AppItem) {
        val key = prefs.appKey(app)
        val isPinned = prefs.isPinned(key)
        val isHidden = prefs.isHidden(key)
        val options = mutableListOf<AppOptionsDialog.Option>()

        options += AppOptionsDialog.Option("Info app") {
            val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${app.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { startActivity(intent) }.onFailure {
                Toast.makeText(this, "Tidak bisa membuka info app", Toast.LENGTH_SHORT).show()
            }
        }
        options += AppOptionsDialog.Option(if (isPinned) "Unpin dari Start" else "Pin ke Start") {
            prefs.togglePin(key); load()
        }
        options += AppOptionsDialog.Option(if (isHidden) "Tampilkan app" else "Sembunyikan app") {
            prefs.toggleHidden(key); load()
        }
        options += AppOptionsDialog.Option("Uninstall") {
            val intent = Intent(Intent.ACTION_DELETE).apply {
                data = Uri.parse("package:${app.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { startActivity(intent) }.onFailure {
                Toast.makeText(this, "Tidak bisa uninstall ${app.label}", Toast.LENGTH_SHORT).show()
            }
        }
        options += AppOptionsDialog.Option("Batal") { }

        AppOptionsDialog.show(this, app.label, options)
    }

    private fun showIconPicker(app: AppItem) {
        val key = prefs.appKey(app)
        val labels = listOf("Default", "Biru", "Hijau", "Oranye", "Ungu", "Merah")
        val values = listOf<String?>(null, "blue", "green", "orange", "purple", "red")
        val options = labels.mapIndexed { index, label ->
            AppOptionsDialog.Option(label) {
                prefs.setIconOverride(key, values[index])
                load()
            }
        }
        AppOptionsDialog.show(this, "Ubah icon: ${app.label}", options)
    }
}
