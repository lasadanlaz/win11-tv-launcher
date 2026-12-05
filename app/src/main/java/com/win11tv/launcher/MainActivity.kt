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
    private var adjustingTaskbar = false
    @Volatile private var cachedAllApps: List<AppItem>? = null
    private var cachedAvatarPath: Triple<String, Long, android.graphics.Bitmap>? = null
    private var loadAppsGeneration: Int = 0
    private var lastAppsLoadMs: Long = 0L
    private var userMenuDialog: android.app.Dialog? = null
    private val pickUserImage = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val path = result.data?.getStringExtra("path")
        if (result.resultCode == RESULT_OK && !path.isNullOrBlank()) {
            handleUserImagePicked(path)
        }
    }
    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            clockHandler.postDelayed(this, 30_000L)
        }
    }
    private val volumeReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            updateVolumeIcon()
        }
    }
    private val weatherHandler = Handler(Looper.getMainLooper())
    private val weatherTick = object : Runnable {
        override fun run() {
            if (binding.weatherOverlay.visibility == View.VISIBLE) {
                loadWeather()
                weatherHandler.postDelayed(this, WEATHER_REFRESH_MS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        System.setProperty("java.net.preferIPv4Stack", "true")
        System.setProperty("java.net.preferIPv6Addresses", "false")
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = LauncherPrefs(this)

        setupTaskbar()
        setupStartMenu()
        updateClock()
        updateUserProfileUi()
        updateVolumeIcon()
        applyTaskbarPosition()
        ensureSystemWallpaper()
        Thread {
            val bmp = runCatching { decodeDesktopWallpaper() }.getOrNull()
            val bg = if (bmp != null) {
                val bd = android.graphics.drawable.BitmapDrawable(resources, bmp).apply {
                    gravity = android.view.Gravity.FILL
                }
                val overlay = android.graphics.drawable.ColorDrawable(0x22000000)
                android.graphics.drawable.LayerDrawable(arrayOf(bd, overlay))
            } else null
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    binding.root.background = bg ?: androidx.core.content.ContextCompat.getDrawable(this, R.drawable.bg_desktop)
                }
            }
        }.start()
    }

    /**
     * Decode wallpaper desktop.
     *
     * Sengaja ARGB_8888, bukan RGB_565: gradasi halus pada wallpaper ini punya
     * ribuan warna unik, dan RGB_565 hanya menyisakan 32 level per kanal
     * sehingga muncul banding ("gradasi minyak"). Bitmap sumber hanya
     * 1280x800, jadi ARGB_8888 = 4 MB (bukan 8.3 MB), cukup murah untuk
     * kualitas yang benar.
     */
    private fun decodeDesktopWallpaper(): android.graphics.Bitmap? {
        val dm = resources.displayMetrics
        val targetW = dm.widthPixels.coerceAtLeast(1)
        val targetH = dm.heightPixels.coerceAtLeast(1)
        val opts = android.graphics.BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        android.graphics.BitmapFactory.decodeResource(resources, R.drawable.win11_dark_grey, opts)

        var sample = 1
        val halfW = (opts.outWidth / 2).coerceAtLeast(1)
        val halfH = (opts.outHeight / 2).coerceAtLeast(1)
        while (halfW / sample >= targetW && halfH / sample >= targetH) {
            sample *= 2
        }

        val decodeOpts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
            inScaled = false
        }
        val decoded = android.graphics.BitmapFactory.decodeResource(resources, R.drawable.win11_dark_grey, decodeOpts)
            ?: return null
        // Jangan pernah upscale: bitmap asli sudah cukup tajam dan upscale hanya
        // menambah byte yang harus disimpan. FILL gravity yang menyesuaikan layar.
        if (decoded.width <= targetW * 2 && decoded.height <= targetH * 2) return decoded

        return runCatching {
            val w = targetW.coerceAtMost(decoded.width)
            val h = (w.toFloat() * decoded.height / decoded.width).toInt().coerceAtLeast(1)
            val scaled = android.graphics.Bitmap.createScaledBitmap(decoded, w, h, true)
            if (scaled !== decoded) decoded.recycle()
            scaled
        }.getOrElse { decoded }
    }

    override fun onResume() {
        super.onResume()
        clockHandler.removeCallbacks(clockTick)
        clockHandler.post(clockTick)
        loadApps(forceReload = true)
        updateUserProfileUi()
        updateVolumeIcon()
        runCatching {
            val f = android.content.IntentFilter().apply {
                addAction("android.media.VOLUME_CHANGED_ACTION")
                addAction("android.media.STREAM_MUTE_CHANGED_ACTION")
                addAction("android.media.MASTER_MUTE_CHANGED_ACTION")
            }
            registerReceiver(volumeReceiver, f)
        }
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockTick)
        runCatching { unregisterReceiver(volumeReceiver) }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            CircularIconFactory.clearCache()
        } else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            CircularIconFactory.trimMemory()
        }
    }

    private fun setupTaskbar() {
        binding.startButton.setOnClickListener { toggleStartMenu() }
        binding.startButton.onFocusChangeListener = focusScale(1.25f)
        binding.searchButton.setOnClickListener { openSearch() }
        binding.searchButton.onFocusChangeListener = focusScale(1.1f)

        binding.trayButton.setOnClickListener { showTrayMenu() }
        binding.trayButton.onFocusChangeListener = focusScale(1.1f)
        binding.wifiButton.setOnClickListener { showWifiStatus() }
        binding.wifiButton.onFocusChangeListener = focusScale(1.1f)
        binding.volumeButton.setOnClickListener { toggleVolumePanel() }
        binding.volumeButton.onFocusChangeListener = focusScale(1.1f)

        binding.volumeOverlay.setOnClickListener { hideVolumePanel() }
        binding.volumeCard.setOnClickListener { /* consume */ }
        binding.volumeBar.onFractionChanged = { f -> setMusicVolumeFraction(f) }
        binding.volumeBar.onMuteToggle = { toggleMute() }
        binding.volumeMuteButton.setOnClickListener { toggleMute() }
        binding.volumeMuteButton.onFocusChangeListener = focusScale(1.1f)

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
        binding.userButton.setOnClickListener { showUserMenu() }
        binding.userButton.onFocusChangeListener = focusScale(1.05f)
        binding.startMenuOverlay.setOnClickListener { hideStartMenu() }
        binding.startMenuCard.setOnClickListener { /* consume */ }
        binding.searchBox.setOnClickListener { openSearch() }
        binding.weatherOverlay.setOnClickListener { hideWeather() }
        binding.weatherCard.setOnClickListener { /* consume */ }
        binding.weatherClose.setOnClickListener { hideWeather() }
    }

    private fun loadApps(forceReload: Boolean = false, onDone: (() -> Unit)? = null) {
        val cached = cachedAllApps
        val now = android.os.SystemClock.elapsedRealtime()
        if (cached != null && (!forceReload || now - lastAppsLoadMs < 30_000L)) {
            refreshAppsUi(cached, onDone)
            return
        }
        val gen = ++loadAppsGeneration
        Thread {
            val all = runCatching { AppRepository.loadAllApps(applicationContext) }.getOrElse { emptyList() }
            if (gen != loadAppsGeneration || isDestroyed || isFinishing) return@Thread
            cachedAllApps = all
            lastAppsLoadMs = android.os.SystemClock.elapsedRealtime()
            runOnUiThread {
                if (gen != loadAppsGeneration || isDestroyed || isFinishing) return@runOnUiThread
                refreshAppsUi(all, onDone)
            }
        }.start()
    }

    private fun refreshAppsUi(onDone: (() -> Unit)? = null) {
        val cached = cachedAllApps ?: run { loadApps(onDone = onDone); return }
        refreshAppsUi(cached, onDone)
    }

    private fun refreshAppsUi(all: List<AppItem>, onDone: (() -> Unit)? = null) {
        val mapped = all.map { applyIconOverride(it) }
        val byKey = mapped.associateBy { prefs.appKey(it) }
        prefs.ensurePinnedDefaults(mapped.map { prefs.appKey(it) })

        val pinnedKeys = prefs.getPinned().filter { byKey.containsKey(it) }
        val pinnedSet = pinnedKeys.toSet()
        val pinnedApps = pinnedKeys.mapNotNull { byKey[it] }
        val otherApps = mapped.filter { !pinnedSet.contains(prefs.appKey(it)) }
        val ordered = pinnedApps + otherApps

        val taskbarApps = pinnedApps.filter { !prefs.isHidden(prefs.appKey(it)) }.take(8)

        pinnedAdapter.update(ordered)
        taskbarAdapter.update(taskbarApps)
        binding.pinnedEmpty.visibility = if (ordered.isEmpty()) View.VISIBLE else View.GONE
        onDone?.invoke()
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
        if (app.iconOverrideRes == resId) return app
        return app.copy(iconOverrideRes = resId)
    }

    private fun showAppOptions(app: AppItem) {
        val key = prefs.appKey(app)
        val isPinned = prefs.isPinned(key)
        val options = mutableListOf<AppOptionsDialog.Option>()

        options += AppOptionsDialog.Option("Info app") { openAppInfo(app) }
        options += AppOptionsDialog.Option(if (isPinned) "Unpin" else "Pin") {
            prefs.togglePin(key)
            refreshAppsUi()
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
                refreshAppsUi()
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
        if (binding.volumeOverlay.visibility == View.VISIBLE) {
            binding.volumeOverlay.visibility = View.GONE
        }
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
        binding.clockTime.text = SimpleDateFormat("hh:mm a", Locale.US).format(now)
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
            // Launch inside the launcher task (no NEW_TASK) so the translucent
            // Settings window keeps the launcher + taskbar visible behind it.
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun updateUserProfileUi() {
        binding.userNameText.text = prefs.getUserName()
        val path = prefs.getUserIconPath()
        if (path != null && java.io.File(path).exists()) {
            val bmp = decodeAvatar(path)
            if (bmp != null) {
                binding.userAvatar.setImageBitmap(bmp)
                binding.userAvatar.imageTintList = null
            } else {
                setDefaultUserAvatar()
            }
        } else {
            setDefaultUserAvatar()
        }
    }

    /**
     * Decode foto profil dengan sample size sesuai ukuran view (maks 168 px).
     * Sebelumnya file 512x512 didecode penuh (1 MB) untuk view 28-64dp.
     * Hasil decode di-cache agar onResume tidak decode ulang.
     */
    private fun decodeAvatar(path: String): android.graphics.Bitmap? {
        val f = java.io.File(path)
        val stamp = f.lastModified() * 31 + f.length()
        cachedAvatarPath?.let { (p, s, bmp) ->
            if (p == path && s == stamp && !bmp.isRecycled) return bmp
        }
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val targetPx = (112f * resources.displayMetrics.density).toInt().coerceIn(96, 256)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetPx && bounds.outHeight / (sample * 2) >= targetPx) {
            sample *= 2
        }
        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            // ARGB_8888: foto profil di view bulat, RGB_565 bikin gradasi kulit
            // dan bayangan terlihat pita. Bitmap-nya kecil (maks 256 px => 256 KB).
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(path, opts) }.getOrNull() ?: return null
        cachedAvatarPath = Triple(path, stamp, bmp)
        return bmp
    }

    private fun setDefaultUserAvatar() {
        binding.userAvatar.setImageResource(R.drawable.ic_user)
        binding.userAvatar.imageTintList = android.content.res.ColorStateList.valueOf(
            androidx.core.content.ContextCompat.getColor(this, R.color.win_text)
        )
    }

    private fun showUserMenu() {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_user_menu)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.window?.setLayout(
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.WRAP_CONTENT
        )
        dialog.window?.setGravity(android.view.Gravity.CENTER)
        dialog.window?.setDimAmount(0.35f)

        val avatar = dialog.findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.userMenuAvatar)
        val nameView = dialog.findViewById<android.widget.TextView>(R.id.userMenuName)
        val closeBtn = dialog.findViewById<android.widget.TextView>(R.id.userMenuClose)

        fun refreshUserMenu() {
            nameView.text = prefs.getUserName()
            val path = prefs.getUserIconPath()
            if (path != null && java.io.File(path).exists()) {
                decodeAvatar(path)?.let { bmp ->
                    avatar.setImageBitmap(bmp)
                    avatar.imageTintList = null
                } ?: run {
                    avatar.setImageResource(R.drawable.ic_user)
                    avatar.imageTintList = android.content.res.ColorStateList.valueOf(
                        androidx.core.content.ContextCompat.getColor(this, R.color.win_text)
                    )
                }
            } else {
                avatar.setImageResource(R.drawable.ic_user)
                avatar.imageTintList = android.content.res.ColorStateList.valueOf(
                    androidx.core.content.ContextCompat.getColor(this, R.color.win_text)
                )
            }
            updateUserProfileUi()
        }

        refreshUserMenu()

        fun info(id: Int, value: String) {
            dialog.findViewById<android.widget.TextView>(id).text = value
        }

        // Nilai dari Build.* murah, tampilkan langsung supaya panel tidak kosong.
        info(R.id.infoModel, android.os.Build.MODEL.ifBlank { "-" })
        info(R.id.infoManufacturer, android.os.Build.MANUFACTURER.ifBlank { "-" })
        info(
            R.id.infoArch,
            android.os.Build.SUPPORTED_ABIS.joinToString(", ").ifBlank { "-" }
        )
        info(
            R.id.infoAndroid,
            "Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})"
        )
        info(R.id.infoBuild, android.os.Build.DISPLAY.ifBlank { android.os.Build.ID })
        info(
            R.id.infoBuildDetail,
            listOf(android.os.Build.ID, android.os.Build.TYPE, android.os.Build.TAGS)
                .filter { it.isNotBlank() }
                .joinToString(" / ")
        )
        info(R.id.infoBuildDate, formatBuildDate())
        info(
            R.id.infoSecurityPatch,
            android.os.Build.VERSION.SECURITY_PATCH.ifBlank { "-" }
        )
        info(R.id.infoPackage, packageName)
        info(R.id.infoSerial, "-")
        info(R.id.infoChipset, "-")
        info(R.id.infoWifiName, "-")
        info(R.id.infoIp, "-")

        val pi = runCatching {
            packageManager.getPackageInfo(packageName, 0)
        }.getOrNull()
        val vName = pi?.versionName ?: "-"
        val vCode = if (android.os.Build.VERSION.SDK_INT >= 28) {
            pi?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION") (pi?.versionCode ?: 0).toLong()
        }
        info(R.id.infoLauncherVersion, "$vName (build $vCode)")

        // Serial, chipset, WiFi dan IP bisa menembak shell/getprop, jadi
        // dikerjakan di background agar dialog tidak nge-freeze saat dibuka.
        Thread {
            val serial = getSerialNumber()
            val chipset = getChipsetName()
            val wifi = getWifiName()
            val ip = getLocalIp()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                info(R.id.infoSerial, serial)
                info(R.id.infoChipset, chipset)
                info(R.id.infoWifiName, wifi)
                info(R.id.infoIp, ip)
            }
        }.start()

        nameView.setOnClickListener { showEditUserNameDialog { refreshUserMenu() } }
        avatar.setOnClickListener {
            userMenuDialog = dialog
            pickUserImage.launch(Intent(this, ImagePickerActivity::class.java))
        }
        closeBtn.setOnClickListener { dialog.dismiss() }

        userMenuDialog = dialog
        dialog.setOnDismissListener { if (userMenuDialog === dialog) userMenuDialog = null }
        dialog.show()
        closeBtn.post { closeBtn.requestFocus() }
    }

    private fun showEditUserNameDialog(onDone: () -> Unit) {
        val input = android.widget.EditText(this).apply {
            setText(prefs.getUserName())
            setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.win_text))
            setHintTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.win_text_dim))
            setSingleLine(true)
            setSelection(text?.length ?: 0)
        }
        androidx.appcompat.app.AlertDialog.Builder(this, R.style.Theme_Win11TVLauncher_Dialog)
            .setTitle("Ubah nama")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty().ifBlank { "TV User" }
                prefs.setUserName(name)
                updateUserProfileUi()
                onDone()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun handleUserImagePicked(path: String) {
        val src = java.io.File(path)
        val dest = java.io.File(filesDir, "user_avatar.jpg")
        runCatching {
            src.inputStream().use { input ->
                java.io.FileOutputStream(dest).use { out -> input.copyTo(out) }
            }
            prefs.setUserIconPath(dest.absolutePath)
            cachedAvatarPath = null
            updateUserProfileUi()
            val dialog = userMenuDialog
            if (dialog != null && dialog.isShowing) {
                val avatar = dialog.findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.userMenuAvatar)
                val bmp = decodeAvatar(dest.absolutePath)
                if (bmp != null) {
                    avatar.setImageBitmap(bmp)
                    avatar.imageTintList = null
                }
            }
        }.onFailure {
            Toast.makeText(this, "Gagal memuat foto", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Nomor seri perangkat. Build.getSerial() butuh izin READ_PHONE_STATE dan
     * sering kosong di TV box, jadi dicoba berlapis sampai ke SystemProperties.
     */
    private fun getSerialNumber(): String {
        val fromBuild = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 26) android.os.Build.getSerial()
            else @Suppress("DEPRECATION") android.os.Build.SERIAL
        }.getOrNull()
        val candidates = listOf(
            fromBuild,
            getSystemProp("ro.serialno"),
            getSystemProp("ro.boot.serialno")
        )
        return candidates.firstOrNull { !it.isNullOrBlank() && it != "unknown" } ?: "-"
    }

    private fun formatBuildDate(): String {
        if (android.os.Build.TIME <= 0L) return "-"
        val fmt = java.text.SimpleDateFormat("d MMM yyyy, HH:mm", java.util.Locale("id", "ID"))
        // Build.TIME selalu epoch UTC. Tanpa timezone eksplisit, SimpleDateFormat
        // memakai zona perangkat (mis. WIB/UTC+7) sehingga jamnya meleset.
        fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return "${fmt.format(java.util.Date(android.os.Build.TIME))} UTC"
    }

    private fun getChipsetName(): String {
        val props = listOf("ro.soc.model", "ro.soc.manufacturer", "ro.board.platform", "ro.hardware", "ro.chipname")
            .mapNotNull { key -> getSystemProp(key)?.takeIf { it.isNotBlank() } }
        val cpuHardware = runCatching {
            java.io.File("/proc/cpuinfo").readLines()
                .firstOrNull { it.startsWith("Hardware", ignoreCase = true) }
                ?.substringAfter(":")?.trim()?.takeIf { it.isNotBlank() }
        }.getOrNull()
        // Dedupe tanpa peduli huruf besar/kecil, dan kalau bentrok pilih
        // penulisan yang lebih rapi ("Amlogic" menang atas "amlogic").
        val merged = LinkedHashMap<String, String>()
        for (part in props + listOfNotNull(cpuHardware)) {
            val key = part.lowercase()
            val existing = merged[key]
            if (existing == null) {
                merged[key] = part
            } else {
                val nicer = if (part.any { it.isUpperCase() } && existing.none { it.isUpperCase() }) part else existing
                merged[key] = nicer
            }
        }
        // Buang nilai yang isinya sama dengan nama pabrikan agar tidak mubazir.
        val maker = android.os.Build.MANUFACTURER.lowercase()
        val parts = merged.values.filter { it.lowercase() != maker || merged.size == 1 }
        return parts.joinToString(" / ").ifBlank { android.os.Build.HARDWARE }
    }

    private fun getWifiName(): String {
        val fromApi = runCatching {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as android.net.wifi.WifiManager
            val ssid = wm.connectionInfo?.ssid?.replace("\"", "")?.trim().orEmpty()
            ssid.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        }.getOrNull()
        if (fromApi != null) return fromApi

        val fromShell = runShellOutput(
            "dumpsys wifi | grep 'SSID:' | grep -m1 'state: COMPLETED'",
            "dumpsys wifi | grep -m1 'SSID:'",
            "cmd wifi status | grep -m1 SSID"
        )
        val parsed = fromShell.lineSequence().mapNotNull { line ->
            val raw = Regex("SSID[:=]\\s*\"?([^,\"\\n]+)\"?").find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            raw.substringBefore(" BSSID:")
                .substringBefore(" bssid:")
                .substringBefore(" nid:")
                .substringBefore(" state:")
                .trim()
                .takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        }.firstOrNull()
        return parsed ?: "Tidak terhubung / tidak diketahui"
    }

    private fun getLocalIp(): String {
        val fromApi = runCatching {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as android.net.wifi.WifiManager
            val ipInt = wm.connectionInfo?.ipAddress ?: 0
            if (ipInt == 0) null else String.format(
                java.util.Locale.US, "%d.%d.%d.%d",
                ipInt and 0xff, (ipInt shr 8) and 0xff, (ipInt shr 16) and 0xff, (ipInt shr 24) and 0xff
            )
        }.getOrNull()
        if (fromApi != null) return fromApi

        val fromShell = runShellOutput("ip -4 addr show wlan0", "ip -4 addr show")
        val ip = Regex("\\binet\\s+(\\d+\\.\\d+\\.\\d+\\.\\d+)").find(fromShell)?.groupValues?.getOrNull(1)
        return ip ?: "Tidak tersedia"
    }

    private fun getSystemProp(key: String): String? {
        return runCatching {
            val c = Class.forName("android.os.SystemProperties")
            val m = c.getMethod("get", String::class.java, String::class.java)
            (m.invoke(null, key, "") as? String)?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: runShellOutput("getprop $key").lineSequence().firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun runShellOutput(vararg commands: String): String {
        fun execAndRead(args: Array<String>): String? = runCatching {
            val proc = Runtime.getRuntime().exec(args)
            val reader = proc.inputStream.bufferedReader()
            val sb = StringBuilder()
            val deadline = System.currentTimeMillis() + 2000
            while (System.currentTimeMillis() < deadline) {
                while (reader.ready()) {
                    val line = reader.readLine() ?: break
                    sb.appendLine(line)
                }
                try { proc.exitValue(); break } catch (_: IllegalThreadStateException) {
                    Thread.sleep(50)
                }
            }
            runCatching { proc.destroy() }
            sb.toString().trim().takeIf { it.isNotBlank() }
        }.getOrNull()

        for (cmd in commands) {
            execAndRead(arrayOf("su", "-c", cmd))?.let { return it }
        }
        for (cmd in commands) {
            execAndRead(arrayOf("sh", "-c", cmd))?.let { return it }
        }
        return ""
    }

    private fun applyTaskbarPosition() {
        val pos = prefs.getTaskbarPosition().coerceIn(0, 100)
        val left = pos.toFloat().coerceAtLeast(0.001f)
        val right = (100 - pos).toFloat().coerceAtLeast(0.001f)
        (binding.taskbarSpacerLeft.layoutParams as? android.widget.LinearLayout.LayoutParams)?.let {
            it.weight = left; binding.taskbarSpacerLeft.layoutParams = it
        }
        (binding.taskbarSpacerRight.layoutParams as? android.widget.LinearLayout.LayoutParams)?.let {
            it.weight = right; binding.taskbarSpacerRight.layoutParams = it
        }
    }

    private fun enterTaskbarAdjustMode() {
        adjustingTaskbar = true
        Toast.makeText(this, "Atur posisi: Kiri/Kanan geser, OK/Back selesai", Toast.LENGTH_SHORT).show()
        hideStartMenu()
    }

    private fun exitTaskbarAdjustMode() {
        if (!adjustingTaskbar) return
        adjustingTaskbar = false
        Toast.makeText(this, "Posisi taskbar disimpan", Toast.LENGTH_SHORT).show()
    }

    private fun showTrayMenu() {
        val view = layoutInflater.inflate(R.layout.popup_tray_menu, null)
        val popup = android.widget.PopupWindow(
            view,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            elevation = dp(8).toFloat()
        }

        fun bind(id: Int, action: () -> Unit) {
            val b = view.findViewById<View>(id)
            b.setOnClickListener { popup.dismiss(); action() }
            b.onFocusChangeListener = focusScale(1.1f)
        }
        bind(R.id.trayClean) { clearRecentAndCache() }
        bind(R.id.trayRecents) { showRecentApps() }
        bind(R.id.trayWeather) { showWeather() }
        bind(R.id.traySettings) { openSettings() }

        view.measure(
            android.view.View.MeasureSpec.UNSPECIFIED,
            android.view.View.MeasureSpec.UNSPECIFIED
        )
        val yOff = -(binding.trayButton.height + view.measuredHeight + dp(8))
        popup.showAsDropDown(binding.trayButton, 0, yOff)
        view.findViewById<View>(R.id.trayClean).post { view.findViewById<View>(R.id.trayClean).requestFocus() }
    }

    private fun showRecentApps() {
        val apps = getRecentApps()
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            background = androidx.core.content.ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_panel)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val title = android.widget.TextView(this).apply {
            text = "Recent Apps"
            setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.win_text))
            textSize = 16f
            setPadding(dp(8), dp(4), dp(8), dp(8))
        }
        container.addView(title)

        val scroll = android.widget.ScrollView(this)
        val list = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        scroll.addView(list)
        container.addView(scroll, android.widget.LinearLayout.LayoutParams(dp(280), dp(300)))

        val popup = android.widget.PopupWindow(
            container,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            elevation = dp(8).toFloat()
        }

        fun refreshList() {
            list.removeAllViews()
            val current = getRecentApps()
            if (current.isEmpty()) {
                val empty = android.widget.TextView(this).apply {
                    text = "Tidak ada app terbaru"
                    setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.win_text_dim))
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                }
                list.addView(empty)
            } else {
                current.forEach { pkg ->
                    val row = android.widget.LinearLayout(this).apply {
                        orientation = android.widget.LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                        isFocusable = true
                        isClickable = true
                        background = androidx.core.content.ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_taskbar_item)
                    }
                    val iconSize = dp(32)
                    val icon = android.widget.ImageView(this).apply {
                        layoutParams = android.widget.LinearLayout.LayoutParams(iconSize, iconSize)
                    }
                    val label = android.widget.TextView(this).apply {
                        layoutParams = android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        setPadding(dp(10), 0, dp(10), 0)
                        setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.win_text))
                        textSize = 14f
                        maxLines = 1
                    }
                    val close = android.widget.TextView(this).apply {
                        text = "✕"
                        textSize = 16f
                        setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.win_text_secondary))
                        setPadding(dp(8), dp(4), dp(8), dp(4))
                        isFocusable = true
                        isClickable = true
                        background = androidx.core.content.ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_taskbar_item)
                    }
                    runCatching {
                        val ai = packageManager.getApplicationInfo(pkg, 0)
                        val appLabel = packageManager.getApplicationLabel(ai).toString()
                        val act = packageManager.getLaunchIntentForPackage(pkg)?.component?.className ?: pkg
                        label.text = appLabel
                        icon.setImageDrawable(
                            CircularIconFactory.get(
                                this@MainActivity,
                                AppItem(label = appLabel, packageName = pkg, activityName = act),
                                iconSize
                            )
                        )
                    }.onFailure {
                        label.text = pkg
                        icon.setImageResource(R.drawable.ic_apps)
                    }
                    val removeAction = {
                        removeRecentApp(pkg)
                        refreshList()
                    }
                    row.setOnClickListener { removeAction() }
                    close.setOnClickListener { removeAction() }
                    row.addView(icon)
                    row.addView(label)
                    row.addView(close)
                    list.addView(row)
                }
            }
        }

        refreshList()
        container.measure(
            android.view.View.MeasureSpec.UNSPECIFIED,
            android.view.View.MeasureSpec.UNSPECIFIED
        )
        val yOff = -(binding.trayButton.height + container.measuredHeight.coerceAtMost(dp(420)) + dp(8))
        popup.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        popup.showAsDropDown(binding.trayButton, -dp(120), yOff)
    }

    private fun isPackageRunning(pkg: String): Boolean {
        runCatching {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val procs = am.runningAppProcesses ?: return@runCatching
            if (procs.any { it.processName == pkg || it.processName.startsWith("$pkg:") }) return true
        }
        val out = runShellOutput("pidof $pkg", "ps -A | grep -F $pkg")
        return out.lineSequence().any { it.contains(pkg) }
    }

    private fun getRecentApps(): List<String> {
        val myPkg = packageName
        val pkgs = linkedSetOf<String>()
        val closedPrefs = getSharedPreferences("launcher_prefs", MODE_PRIVATE)

        fun isExcluded(pkg: String): Boolean {
            return pkg.isBlank() || pkg == myPkg ||
                pkg == "com.android.systemui" ||
                pkg.startsWith("com.google.android.inputmethod") ||
                pkg.startsWith("com.android.inputmethod")
        }

        // 1) From launcher prefs (recorded on app launch) - most reliable
        prefs.getRecentApps().forEach { key ->
            val pkg = key.substringBefore("/")
            val closedTs = closedPrefs.getLong("recent_closed_$pkg", 0L)
            if (!isExcluded(pkg) && closedTs == 0L) pkgs.add(pkg)
        }

        val bootTime = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()

        // 2) UsageStatsManager - only apps used since boot, respect closed timestamp
        runCatching {
            val usm = getSystemService(android.content.Context.USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(android.app.usage.UsageStatsManager.INTERVAL_BEST, bootTime - 60_000L, now)
            stats?.asSequence()
                ?.filter { it.lastTimeUsed >= bootTime }
                ?.sortedByDescending { it.lastTimeUsed }
                ?.forEach { s ->
                    val pkg = s.packageName ?: return@forEach
                    val closedTs = closedPrefs.getLong("recent_closed_$pkg", 0L)
                    if (!isExcluded(pkg) && s.lastTimeUsed > closedTs) pkgs.add(pkg)
                }
        }

        // 3) Root dumpsys recents fallback - only if still empty; include only tasks active since boot context
        if (pkgs.isEmpty()) {
            runCatching {
                val out = runShellOutput("dumpsys activity recents | grep -o 'cmp=[^ /}]*' | head -15")
                out.lineSequence().forEach { line ->
                    val pkg = line.substringAfter("cmp=").trim().substringBefore("/")
                    val closedTs = closedPrefs.getLong("recent_closed_$pkg", 0L)
                    if (!isExcluded(pkg) && !pkg.startsWith("android") && closedTs == 0L && isPackageRunning(pkg)) pkgs.add(pkg)
                }
            }
        }

        return pkgs.filter { pkg ->
            runCatching { packageManager.getApplicationInfo(pkg, 0) }.isSuccess
        }.take(12)
    }

    private fun removeRecentApp(pkg: String) {
        // Mark closed in prefs for all keys of this package
        prefs.getRecentApps().filter { it.substringBefore("/") == pkg }.forEach { prefs.removeRecentApp(it) }
        // Also ensure a closed marker exists even if not in list
        prefs.removeRecentApp(pkg)

        runCatching {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            am.appTasks.forEach { t ->
                runCatching {
                    if (t.taskInfo?.baseActivity?.packageName == pkg) t.finishAndRemoveTask()
                }
            }
            @Suppress("DEPRECATION")
            am.killBackgroundProcesses(pkg)
        }
        runShell("am force-stop $pkg")
    }

    private fun hideWeather() {
        weatherHandler.removeCallbacks(weatherTick)
        binding.weatherOverlay.visibility = View.GONE
    }

    private fun showWeather() {
        hideStartMenu()
        binding.weatherOverlay.visibility = View.VISIBLE
        binding.weatherTitle.text = "Cuaca"
        binding.weatherClose.requestFocus()
        loadWeather()
        weatherHandler.removeCallbacks(weatherTick)
        weatherHandler.postDelayed(weatherTick, WEATHER_REFRESH_MS)
    }

    private fun loadWeather() {
        binding.weatherUpdated.text = "Open-Meteo • memuat..."
        binding.weatherStatus.visibility = View.VISIBLE
        binding.weatherStatus.text = "Memuat data cuaca realtime..."
        binding.weatherContent.visibility = View.GONE
        binding.weatherContent.removeAllViews()

        Thread {
            val result = runCatching { fetchWeather() }.getOrElse {
                WeatherData(error = it.message ?: "Gagal memuat cuaca")
            }
            runOnUiThread {
                if (binding.weatherOverlay.visibility != View.VISIBLE) return@runOnUiThread
                renderWeather(result)
            }
        }.start()
    }

    private data class WeatherHour(val time: String, val temp: Int, val desc: String, val emoji: String)
    private data class WeatherData(
        val location: String = "Siasem, Wanasari · Brebes",
        val source: String = "Open-Meteo",
        val updated: String = "",
        val temp: Int = 0,
        val feels: Int? = null,
        val desc: String = "",
        val emoji: String = "☁",
        val humidity: String = "-",
        val wind: String = "-",
        val cloud: Int? = null,
        val hours: List<WeatherHour> = emptyList(),
        val error: String? = null
    )

    private fun fetchWeather(): WeatherData {
        return runCatching { fetchOpenMeteo() }.getOrElse { e1 ->
            runCatching { fetchBmkgForecast() }.getOrElse { e2 ->
                WeatherData(error = "Open-Meteo: ${e1.message} | BMKG: ${e2.message}")
            }
        }
    }

    /**
     * Open-Meteo "current" is model analysis refreshed every 15 minutes.
     * It also reports cloud cover, which is far more reliable for "mendung"
     * than the BMKG hourly forecast.
     */
    private fun fetchOpenMeteo(): WeatherData {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=-6.8803&longitude=109.0123" +
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,precipitation," +
            "weather_code,cloud_cover,wind_speed_10m,wind_direction_10m" +
            "&hourly=temperature_2m,weather_code,cloud_cover,precipitation" +
            "&timezone=Asia%2FJakarta&forecast_days=2"
        val root = org.json.JSONObject(httpGet(url))
        val cur = root.getJSONObject("current")

        val temp = Math.round(cur.optDouble("temperature_2m", 0.0)).toInt()
        val feels = Math.round(cur.optDouble("apparent_temperature", 0.0)).toInt()
        val code = cur.optInt("weather_code", 0)
        val cloud = cur.optInt("cloud_cover", 0)
        val precip = cur.optDouble("precipitation", 0.0)
        val humidity = cur.optInt("relative_humidity_2m", 0)
        val wind = cur.optDouble("wind_speed_10m", 0.0)
        val windDeg = cur.optInt("wind_direction_10m", 0)

        val inFmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US)
        val hourFmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale("id", "ID"))
        val timeStr = cur.optString("time")
        val updated = runCatching { hourFmt.format(inFmt.parse(timeStr)!!) + " WIB" }.getOrDefault(timeStr)

        val hours = mutableListOf<WeatherHour>()
        val hourly = root.optJSONObject("hourly")
        if (hourly != null) {
            val times = hourly.optJSONArray("time")
            val temps = hourly.optJSONArray("temperature_2m")
            val codes = hourly.optJSONArray("weather_code")
            val clouds = hourly.optJSONArray("cloud_cover")
            val precs = hourly.optJSONArray("precipitation")
            if (times != null && temps != null && codes != null) {
                val currentHour = if (timeStr.length >= 13) timeStr.substring(0, 13) + ":00" else timeStr
                var start = 0
                for (i in 0 until times.length()) {
                    if (times.optString(i) >= currentHour) {
                        start = i
                        break
                    }
                }
                for (i in start until minOf(times.length(), start + 8)) {
                    val t = times.optString(i)
                    val label = runCatching { hourFmt.format(inFmt.parse(t)!!) }.getOrDefault("")
                    val c = codes.optInt(i, 0)
                    val cl = clouds?.optInt(i, 0) ?: 0
                    val pr = precs?.optDouble(i, 0.0) ?: 0.0
                    hours.add(
                        WeatherHour(
                            label,
                            Math.round(temps.optDouble(i, 0.0)).toInt(),
                            describeCurrent(c, cl, pr),
                            currentEmoji(c, cl, pr)
                        )
                    )
                }
            }
        }

        return WeatherData(
            location = "Siasem, Wanasari · Brebes",
            source = "Open-Meteo",
            updated = updated,
            temp = temp,
            feels = feels,
            desc = describeCurrent(code, cloud, precip),
            emoji = currentEmoji(code, cloud, precip),
            humidity = "$humidity%",
            wind = "${Math.round(wind)} km/j • ${windDirection(windDeg)}",
            cloud = cloud,
            hours = hours
        )
    }

    private fun fetchBmkgForecast(): WeatherData {
        val json = httpGet("https://api.bmkg.go.id/publik/prakiraan-cuaca?adm4=33.29.08.2013")
        val root = org.json.JSONObject(json)
        val data0 = root.getJSONArray("data").getJSONObject(0)
        val lokasi = data0.optJSONObject("lokasi") ?: org.json.JSONObject()
        val locName = listOf(lokasi.optString("desa"), lokasi.optString("kecamatan"), lokasi.optString("kotkab"))
            .filter { it.isNotBlank() }.joinToString(", ")
        val cuacaArr = data0.getJSONArray("cuaca")
        val all = mutableListOf<org.json.JSONObject>()
        for (i in 0 until cuacaArr.length()) {
            val dayArr = cuacaArr.optJSONArray(i) ?: continue
            for (j in 0 until dayArr.length()) all.add(dayArr.getJSONObject(j))
        }
        if (all.isEmpty()) {
            return WeatherData(
                location = locName.ifBlank { "Siasem, Wanasari · Brebes" },
                source = "BMKG",
                error = "Data cuaca kosong"
            )
        }

        val now = System.currentTimeMillis()
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
        var cur = all.first()
        var best = Long.MAX_VALUE
        for (item in all) {
            val dt = item.optString("utc_datetime", item.optString("datetime"))
            val ms = runCatching { fmt.parse(dt.replace('T', ' ').removeSuffix("Z").trim())?.time ?: Long.MAX_VALUE }.getOrDefault(Long.MAX_VALUE)
            val diff = kotlin.math.abs(ms - now)
            if (diff < best) {
                best = diff
                cur = item
            }
        }

        val localFmtIn = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        val localFmtOut = java.text.SimpleDateFormat("EEE, dd MMM HH:mm", java.util.Locale("id", "ID"))
        val hourFmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale("id", "ID"))
        val curLocal = cur.optString("local_datetime", "")
        val updated = runCatching { localFmtOut.format(localFmtIn.parse(curLocal.replace('T', ' '))!!) + " WIB" }.getOrDefault(curLocal)

        val hours = all.filter { item ->
            val dt = item.optString("utc_datetime", item.optString("datetime"))
            val ms = runCatching { fmt.parse(dt.replace('T', ' ').removeSuffix("Z").trim())?.time ?: 0L }.getOrDefault(0L)
            ms >= now - 3_600_000L
        }.take(8).map { item ->
            val lt = item.optString("local_datetime", "")
            val h = runCatching { hourFmt.format(localFmtIn.parse(lt.replace('T', ' '))!!) }.getOrDefault("")
            val c = item.optInt("weather")
            WeatherHour(h, item.optInt("t"), item.optString("weather_desc"), bmkgEmoji(c))
        }

        val code = cur.optInt("weather")
        return WeatherData(
            location = locName.ifBlank { "Siasem, Wanasari · Brebes" },
            source = "BMKG",
            updated = updated,
            temp = cur.optInt("t"),
            desc = cur.optString("weather_desc"),
            emoji = bmkgEmoji(code),
            humidity = "${cur.optInt("hu")}%",
            wind = "${cur.optDouble("ws", 0.0).toInt()} km/j • ${cur.optString("wd")}",
            hours = hours
        )
    }

    private fun windDirection(deg: Int): String {
        val dirs = arrayOf("U", "TL", "T", "TG", "S", "BD", "B", "BL")
        return dirs[((((deg % 360) + 360) % 360 + 22) / 45) % 8]
    }

    private fun describeCurrent(code: Int, cloud: Int, precip: Double): String {
        if (code in 95..99) return wmoDescription(code)
        if (code in 45..48) return wmoDescription(code)
        if (code >= 51 && precip >= 0.2) return wmoDescription(code)
        return when {
            cloud >= 85 -> "Mendung"
            cloud >= 60 -> "Berawan"
            cloud >= 25 -> "Cerah Berawan"
            else -> "Cerah"
        }
    }

    private fun currentEmoji(code: Int, cloud: Int, precip: Double): String {
        if (code in 95..99) return wmoEmoji(code)
        if (code in 45..48) return wmoEmoji(code)
        if (code >= 51 && precip >= 0.2) return wmoEmoji(code)
        return when {
            cloud >= 85 -> "☁"
            cloud >= 25 -> "⛅"
            else -> "☀"
        }
    }

    private fun wmoDescription(code: Int): String = when (code) {
        0 -> "Cerah"
        1 -> "Cerah Berawan"
        2 -> "Berawan"
        3 -> "Mendung"
        45, 48 -> "Kabut"
        51, 53, 55 -> "Gerimis"
        56, 57 -> "Gerimis beku"
        61 -> "Hujan ringan"
        63 -> "Hujan sedang"
        65 -> "Hujan lebat"
        66, 67 -> "Hujan beku"
        71, 73, 75 -> "Hujan salju"
        77 -> "Butiran salju"
        80 -> "Hujan ringan"
        81 -> "Hujan sedang"
        82 -> "Hujan lebat"
        85, 86 -> "Hujan salju"
        95 -> "Badai petir"
        96, 99 -> "Badai petir + es"
        else -> "Berawan"
    }

    private fun wmoEmoji(code: Int): String = when (code) {
        0 -> "☀"
        1, 2 -> "⛅"
        3 -> "☁"
        45, 48 -> "🌫"
        51, 53, 55, 56, 57 -> "🌦"
        61, 63, 80, 81 -> "🌧"
        65, 82, 95, 96, 99 -> "⛈"
        71, 73, 75, 77, 85, 86 -> "❄"
        else -> "☁"
    }

    private fun bmkgEmoji(code: Int): String = when (code) {
        0 -> "☀"
        1, 2 -> "⛅"
        3, 4 -> "☁"
        5, 10, 45 -> "🌫"
        60, 61 -> "🌦"
        63 -> "🌧"
        80, 95, 96, 97 -> "⛈"
        else -> if (code >= 60) "🌧" else "☁"
    }

    private fun renderWeather(w: WeatherData) {
        binding.weatherStatus.visibility = View.GONE
        binding.weatherUpdated.text = if (w.error != null) "${w.source} • gagal" else "${w.source} • ${w.updated}"
        binding.weatherContent.visibility = View.VISIBLE
        binding.weatherContent.removeAllViews()
        val ctx = this
        val text = androidx.core.content.ContextCompat.getColor(ctx, R.color.win_text)
        val secondary = androidx.core.content.ContextCompat.getColor(ctx, R.color.win_text_secondary)
        val accent = androidx.core.content.ContextCompat.getColor(ctx, R.color.win_accent)

        if (w.error != null) {
            binding.weatherStatus.visibility = View.VISIBLE
            binding.weatherStatus.text = "Gagal memuat cuaca: ${w.error}"
            binding.weatherContent.visibility = View.GONE
            return
        }

        val top = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        val left = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL; layoutParams = android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        left.addView(android.widget.TextView(ctx).apply { this.text = w.location; setTextColor(secondary); textSize = 12f })
        val tempRow = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.TOP }
        tempRow.addView(android.widget.TextView(ctx).apply { this.text = "${w.temp}°"; setTextColor(text); textSize = 42f; setTypeface(typeface, android.graphics.Typeface.BOLD) })
        tempRow.addView(android.widget.TextView(ctx).apply { this.text = "C"; setTextColor(secondary); textSize = 16f; setPadding(0, dp(8), 0, 0) })
        left.addView(tempRow)
        left.addView(android.widget.TextView(ctx).apply {
            this.text = if (w.feels != null) "${w.desc} · terasa ${w.feels}°" else w.desc
            setTextColor(text)
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        top.addView(left)
        top.addView(android.widget.TextView(ctx).apply {
            this.text = w.emoji
            textSize = 40f
            setTextColor(accent)
            gravity = android.view.Gravity.CENTER
        })
        binding.weatherContent.addView(top)

        val tiles = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        fun tile(label: String, value: String): android.view.View {
            return android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                background = androidx.core.content.ContextCompat.getDrawable(ctx, R.drawable.bg_taskbar_item)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.marginEnd = dp(6) }
                addView(android.widget.TextView(ctx).apply { this.text = label; setTextColor(secondary); textSize = 11f })
                addView(android.widget.TextView(ctx).apply { this.text = value; setTextColor(text); textSize = 13f; setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, dp(2), 0, 0) })
            }
        }
        tiles.addView(tile("Kelembapan", w.humidity))
        if (w.cloud != null) tiles.addView(tile("Awan", "${w.cloud}%"))
        val windTile = tile("Angin", w.wind)
        (windTile.layoutParams as android.widget.LinearLayout.LayoutParams).marginEnd = 0
        tiles.addView(windTile)
        binding.weatherContent.addView(tiles)

        if (w.hours.isNotEmpty()) {
            binding.weatherContent.addView(android.widget.TextView(ctx).apply {
                this.text = "Prakiraan berikutnya"
                setTextColor(secondary); textSize = 11f; setPadding(0, dp(14), 0, dp(8))
            })
            val row = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
            w.hours.take(4).forEach { h ->
                val item = android.widget.LinearLayout(ctx).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    gravity = android.view.Gravity.CENTER_HORIZONTAL
                    layoutParams = android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                item.addView(android.widget.TextView(ctx).apply { this.text = h.time; setTextColor(secondary); textSize = 11f })
                item.addView(android.widget.TextView(ctx).apply { this.text = h.emoji; textSize = 20f; setPadding(0, dp(4), 0, dp(4)) })
                item.addView(android.widget.TextView(ctx).apply { this.text = "${h.temp}°"; setTextColor(text); textSize = 13f; setTypeface(typeface, android.graphics.Typeface.BOLD) })
                row.addView(item)
            }
            binding.weatherContent.addView(row)
        }
    }

    private fun httpGet(urlStr: String): String {
        return runCatching { httpGetOnce(urlStr) }.getOrElse { e1 ->
            runCatching { httpGetIpv4(urlStr) }.getOrElse { e2 ->
                throw java.io.IOException("${e1.message} | ipv4: ${e2.message}")
            }
        }
    }

    private fun httpGetOnce(urlStr: String): String {
        val conn = java.net.URL(urlStr).openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 7000
        conn.readTimeout = 7000
        conn.setRequestProperty("User-Agent", "Win11TVLauncher/1.0")
        return conn.inputStream.bufferedReader().readText()
    }

    private fun httpGetIpv4(urlStr: String): String {
        val url = java.net.URL(urlStr)
        val host = url.host
        val port = if (url.port == -1) url.defaultPort else url.port
        val ipv4 = java.net.InetAddress.getAllByName(host).firstOrNull { it is java.net.Inet4Address }
            ?: throw java.io.IOException("No IPv4 for $host")
        val ipUrl = java.net.URL(url.protocol, ipv4.hostAddress, url.port, url.file)
        val conn = ipUrl.openConnection() as javax.net.ssl.HttpsURLConnection
        conn.connectTimeout = 7000
        conn.readTimeout = 7000
        conn.setRequestProperty("User-Agent", "Win11TVLauncher/1.0")
        conn.setRequestProperty("Host", host)
        val sslFactory = javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory
        fun wrap(socket: java.net.Socket): java.net.Socket {
            val s = try {
                val f = android.net.SSLCertificateSocketFactory.getDefault(7000) as android.net.SSLCertificateSocketFactory
                val ss = f.createSocket(socket, host, port, true) as javax.net.ssl.SSLSocket
                try { f.setHostname(ss, host) } catch (_: Throwable) {}
                ss
            } catch (_: Throwable) {
                val ss = sslFactory.createSocket(socket, host, port, true) as javax.net.ssl.SSLSocket
                val params = ss.sslParameters
                params.serverNames = listOf(javax.net.ssl.SNIHostName(host))
                ss.sslParameters = params
                ss
            }
            try { s.startHandshake() } catch (_: Throwable) {}
            return s
        }
        conn.sslSocketFactory = object : javax.net.ssl.SSLSocketFactory() {
            override fun getDefaultCipherSuites(): Array<String> = sslFactory.defaultCipherSuites
            override fun getSupportedCipherSuites(): Array<String> = sslFactory.supportedCipherSuites
            override fun createSocket(s: java.net.Socket?, h: String?, p: Int, a: Boolean): java.net.Socket {
                val base = s ?: java.net.Socket(ipv4, port)
                return wrap(base)
            }
            override fun createSocket(h: String?, p: Int): java.net.Socket = wrap(java.net.Socket(ipv4, p))
            override fun createSocket(h: String?, p: Int, lh: java.net.InetAddress?, lp: Int): java.net.Socket = wrap(java.net.Socket(ipv4, p, lh, lp))
            override fun createSocket(a: java.net.InetAddress?, p: Int): java.net.Socket = wrap(java.net.Socket(ipv4, p))
            override fun createSocket(a: java.net.InetAddress?, p: Int, la: java.net.InetAddress?, lp: Int): java.net.Socket = wrap(java.net.Socket(ipv4, p, la, lp))
        }
        conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, session ->
            javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify(host, session)
        }
        return conn.inputStream.bufferedReader().readText()
    }

    private fun showWifiStatus() {
        val name = getWifiName()
        val tv = android.widget.TextView(this).apply {
            text = name
            setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.win_text))
            textSize = 14f
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = androidx.core.content.ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_panel)
        }
        val popup = android.widget.PopupWindow(
            tv,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            false
        ).apply {
            isOutsideTouchable = true
            elevation = dp(8).toFloat()
        }
        tv.measure(android.view.View.MeasureSpec.UNSPECIFIED, android.view.View.MeasureSpec.UNSPECIFIED)
        val yOff = -(binding.wifiButton.height + tv.measuredHeight + dp(8))
        popup.showAsDropDown(binding.wifiButton, 0, yOff)
        binding.root.postDelayed({ if (popup.isShowing) popup.dismiss() }, 8000)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun isMusicMuted(am: android.media.AudioManager): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            am.isStreamMute(android.media.AudioManager.STREAM_MUSIC)
        } else {
            am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) == 0
        }

    private fun toggleMute() {
        val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        val muted = isMusicMuted(am)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            am.adjustStreamVolume(
                android.media.AudioManager.STREAM_MUSIC,
                if (muted) android.media.AudioManager.ADJUST_UNMUTE else android.media.AudioManager.ADJUST_MUTE,
                0
            )
        } else {
            @Suppress("DEPRECATION")
            am.setStreamMute(android.media.AudioManager.STREAM_MUSIC, !muted)
        }
        updateVolumeIcon()
    }

    private fun toggleVolumePanel() {
        if (binding.volumeOverlay.visibility == View.VISIBLE) hideVolumePanel() else showVolumePanel()
    }

    private fun showVolumePanel() {
        binding.volumeOverlay.visibility = View.VISIBLE
        updateVolumeIcon()
        binding.volumeOverlay.post {
            if (isFinishing || isDestroyed) return@post
            val card = binding.volumeCard
            val cardWidth = card.layoutParams.width.takeIf { it > 0 } ?: dp(72)
            card.measure(
                View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val overlayLoc = IntArray(2)
            val buttonLoc = IntArray(2)
            val taskbarLoc = IntArray(2)
            binding.volumeOverlay.getLocationOnScreen(overlayLoc)
            binding.volumeButton.getLocationOnScreen(buttonLoc)
            binding.taskbar.getLocationOnScreen(taskbarLoc)

            val buttonCenterX = buttonLoc[0] - overlayLoc[0] + binding.volumeButton.width / 2
            val left = (buttonCenterX - cardWidth / 2)
                .coerceIn(dp(8), (binding.volumeOverlay.width - cardWidth - dp(8)).coerceAtLeast(dp(8)))
            val top = (taskbarLoc[1] - overlayLoc[1] - card.measuredHeight - dp(8)).coerceAtLeast(dp(8))

            val lp = card.layoutParams as android.widget.FrameLayout.LayoutParams
            lp.gravity = android.view.Gravity.TOP or android.view.Gravity.START
            lp.leftMargin = left
            lp.topMargin = top
            card.layoutParams = lp

            card.alpha = 0f
            card.translationY = dp(16).toFloat()
            card.animate().alpha(1f).translationY(0f).setDuration(160).start()
            binding.volumeBar.requestFocus()
        }
    }

    private fun hideVolumePanel() {
        if (binding.volumeOverlay.visibility != View.VISIBLE) return
        binding.volumeCard.animate().alpha(0f).translationY(dp(12).toFloat()).setDuration(120)
            .withEndAction {
                binding.volumeOverlay.visibility = View.GONE
                binding.volumeButton.requestFocus()
            }.start()
    }

    private fun setMusicVolumeFraction(fraction: Float) {
        val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = Math.round(fraction.coerceIn(0f, 1f) * max).coerceIn(0, max)
        if (target > 0 && isMusicMuted(am)) {
            am.adjustStreamVolume(
                android.media.AudioManager.STREAM_MUSIC,
                android.media.AudioManager.ADJUST_UNMUTE,
                0
            )
        }
        am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, target, 0)
        updateVolumeIcon()
    }

    private fun updateVolumeIcon() {
        val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val current = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        val muted = isMusicMuted(am)
        binding.volumeButton.setImageResource(
            if (muted) R.drawable.ic_volume_mute else R.drawable.ic_volume
        )
        if (binding.volumeOverlay.visibility == View.VISIBLE) {
            binding.volumeBar.fraction = if (muted) 0f else current.toFloat() / max
            binding.volumePercent.text = "${current * 100 / max}%"
            binding.volumeMuteButton.setImageResource(
                if (muted) R.drawable.ic_volume_mute else R.drawable.ic_volume
            )
        }
    }

    private fun showPowerOptions() {
        val options = listOf(
            AppOptionsDialog.Option("Shutdown") { doShutdown() },
            AppOptionsDialog.Option("Reboot") { doReboot() },
            AppOptionsDialog.Option("Sleep") { doSleep() },
            AppOptionsDialog.Option(cursorSizeLabel()) { showCursorSizeOptions() },
            AppOptionsDialog.Option("Atur posisi taskbar") { enterTaskbarAdjustMode() },
            AppOptionsDialog.Option("Wallpaper sistem") { applySystemWallpaper(force = true) },
            AppOptionsDialog.Option("Close") { hideStartMenu() }
        )
        AppOptionsDialog.show(this, "Power & Options", options)
    }

    private fun cursorSizeLabel(): String =
        if (getCursorSize() == 1) "Ukuran kursor: Kecil" else "Ukuran kursor: Sedang"

    private fun getCursorSize(): Int = runCatching {
        Settings.Secure.getInt(contentResolver, "accessibility_large_pointer_icon", 0)
    }.getOrDefault(0)

    private fun showCursorSizeOptions() {
        val current = getCursorSize()
        val options = listOf(
            AppOptionsDialog.Option(if (current == 0) "\u2713 Sedang" else "Sedang") { applyCursorSize(0) },
            AppOptionsDialog.Option(if (current == 1) "\u2713 Kecil" else "Kecil") { applyCursorSize(1) },
            AppOptionsDialog.Option("Close") { }
        )
        AppOptionsDialog.show(this, "Ukuran kursor", options)
    }

    private fun applyCursorSize(value: Int) {
        Thread {
            val ok = runCatching {
                Runtime.getRuntime().exec(
                    arrayOf("su", "-c", "settings put secure accessibility_large_pointer_icon $value")
                ).waitFor() == 0
            }.getOrDefault(false)
            runOnUiThread {
                if (!ok) {
                    Toast.makeText(this, "Gagal mengubah ukuran kursor (root diperlukan)", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                forcePointerReload()
                Toast.makeText(this, "Ukuran kursor disimpan", Toast.LENGTH_SHORT).show()
                AppOptionsDialog.show(
                    this, "Terapkan sekarang?",
                    listOf(
                        AppOptionsDialog.Option("Reboot sekarang") { doReboot() },
                        AppOptionsDialog.Option("Nanti") { }
                    )
                )
            }
        }.start()
    }

    /** Forces InputManager to reload the system pointer icon (TYPE_TEXT -> TYPE_DEFAULT). */
    private fun forcePointerReload() {
        runCatching {
            val imClass = Class.forName("android.hardware.input.InputManager")
            val im = imClass.getMethod("getInstance").invoke(null)
            val setType = imClass.getMethod("setPointerIconType", Int::class.javaPrimitiveType)
            setType.invoke(im, 1008) // PointerIcon.TYPE_TEXT
            Thread.sleep(80)
            setType.invoke(im, 1000) // PointerIcon.TYPE_DEFAULT
        }
    }

    private fun ensureSystemWallpaper() {
        if (prefs.isSystemWallpaperApplied()) return
        applySystemWallpaper(force = false)
    }

    private fun applySystemWallpaper(force: Boolean) {
        Thread {
            val ok = runCatching {
                val dm = resources.displayMetrics
                val screenW = dm.widthPixels.coerceAtLeast(1)
                val screenH = dm.heightPixels.coerceAtLeast(1)
                // ARGB_8888 supaya gradasi wallpaper tidak banding. Bitmap ini
                // hanya sementara: dibuat, di-set ke WallpaperManager, lalu
                // di-recycle, jadi tidak menambah RAM tetap proses ini.
                val out = android.graphics.Bitmap.createBitmap(
                    screenW, screenH, android.graphics.Bitmap.Config.ARGB_8888
                )
                val canvas = android.graphics.Canvas(out)
                canvas.drawColor(android.graphics.Color.BLACK)
                val src = android.graphics.BitmapFactory.decodeResource(
                    resources,
                    R.drawable.win11_dark_grey,
                    android.graphics.BitmapFactory.Options().apply {
                        inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                    }
                ) ?: return@runCatching false
                val dst = android.graphics.Rect(0, 0, screenW, screenH)
                canvas.drawBitmap(
                    src, null, dst,
                    android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                )
                canvas.drawRect(dst, android.graphics.Paint().apply { color = 0x22000000 })
                src.recycle()
                val wm = android.app.WallpaperManager.getInstance(applicationContext)
                if (android.os.Build.VERSION.SDK_INT >= 24) {
                    wm.setBitmap(out, null, true, android.app.WallpaperManager.FLAG_SYSTEM)
                } else {
                    wm.setBitmap(out)
                }
                out.recycle()
                true
            }.getOrElse { false }
            prefs.setSystemWallpaperApplied(ok)
            if (force) {
                runOnUiThread {
                    Toast.makeText(
                        this@MainActivity,
                        if (ok) "Wallpaper sistem disamakan" else "Gagal set wallpaper sistem",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }.start()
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
        Thread {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val miBefore = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(miBefore)
            val beforeAvail = miBefore.availMem

            val recentPkgs = linkedSetOf<String>()
            prefs.getRecentApps().forEach { recentPkgs.add(it.substringBefore("/")) }
            getRecentApps().forEach { recentPkgs.add(it) }
            recentPkgs.remove(packageName)

            recentPkgs.forEach { pkg ->
                runCatching {
                    am.appTasks.forEach { t ->
                        runCatching { if (t.taskInfo?.baseActivity?.packageName == pkg) t.finishAndRemoveTask() }
                    }
                }
                runCatching { @Suppress("DEPRECATION") am.killBackgroundProcesses(pkg) }
                runShell("am force-stop $pkg")
            }

            runCatching {
                am.appTasks.forEach { t ->
                    runCatching {
                        val pkg = t.taskInfo?.baseActivity?.packageName
                        if (pkg != null && pkg != packageName) t.finishAndRemoveTask()
                    }
                }
            }
            prefs.clearRecentApps()

            binding.root.postDelayed({
                android.util.Log.e("WIN11TV", "clearRecent callback finishing=$isFinishing destroyed=$isDestroyed pkgs=${recentPkgs.size}")
                if (isFinishing || isDestroyed) return@postDelayed
                val miAfter = android.app.ActivityManager.MemoryInfo()
                am.getMemoryInfo(miAfter)
                val freedMb = ((miAfter.availMem - beforeAvail).coerceAtLeast(0L)) / (1024 * 1024)
                val usedPct = if (miAfter.totalMem > 0) ((miAfter.totalMem - miAfter.availMem) * 100 / miAfter.totalMem).toInt() else 0
                val msg = buildString {
                    append("Memori $usedPct% terpakai")
                    append(" · Ditutup ${recentPkgs.size} app")
                    if (freedMb > 0) append(" · ${freedMb}MB dibebaskan")
                }
                val container = android.widget.LinearLayout(this@MainActivity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    background = androidx.core.content.ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_panel)
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                }
                val tv = android.widget.TextView(this@MainActivity).apply {
                    text = msg
                    setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.win_text))
                    textSize = 14f
                }
                container.addView(tv)
                val trackW = dp(220)
                val trackH = dp(4)
                val track = android.widget.FrameLayout(this@MainActivity).apply {
                    val bg = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(2).toFloat()
                        setColor(0x40FFFFFF)
                    }
                    background = bg
                    layoutParams = android.widget.LinearLayout.LayoutParams(trackW, trackH).apply { topMargin = dp(8) }
                }
                val fillW = (trackW * usedPct / 100f).toInt().coerceAtLeast(0)
                val fill = android.view.View(this@MainActivity).apply {
                    val bg = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(2).toFloat()
                        setColor(if (usedPct > 85) 0xFFFF9F0A.toInt() else android.graphics.Color.WHITE)
                    }
                    background = bg
                }
                track.addView(fill, android.widget.FrameLayout.LayoutParams(fillW, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
                container.addView(track)
                container.measure(android.view.View.MeasureSpec.UNSPECIFIED, android.view.View.MeasureSpec.UNSPECIFIED)
                val popup = android.widget.PopupWindow(
                    container,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    false
                ).apply {
                    isOutsideTouchable = true
                    isClippingEnabled = false
                    elevation = dp(12).toFloat()
                }
                val anchor = binding.trayButton
                var showErr: String? = null
                val shown = runCatching {
                    if (!anchor.isAttachedToWindow) { showErr = "not_attached"; return@runCatching false }
                    val loc = IntArray(2)
                    anchor.getLocationOnScreen(loc)
                    val x = (loc[0] + anchor.width / 2 - container.measuredWidth / 2).coerceAtLeast(dp(8))
                    val y = (loc[1] - container.measuredHeight - dp(12)).coerceAtLeast(dp(8))
                    android.util.Log.e("WIN11TV", "clearRecent popup loc=${loc[0]},${loc[1]} anchor=${anchor.width}x${anchor.height} pop=${container.measuredWidth}x${container.measuredHeight} xy=$x,$y")
                    popup.showAtLocation(window.decorView, android.view.Gravity.NO_GRAVITY, x, y)
                    android.util.Log.e("WIN11TV", "clearRecent popup showing=${popup.isShowing}")
                    true
                }.getOrElse { e -> showErr = e.message; android.util.Log.e("WIN11TV", "clearRecent popup err", e); false }
                if (!shown) {
                    android.util.Log.e("WIN11TV", "clearRecent popup fallback err=$showErr")
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                } else {
                    binding.root.postDelayed({ if (popup.isShowing) popup.dismiss() }, 8000)
                }
            }, 500)
        }.start()
    }

    private fun runShell(vararg commands: String) {
        commands.forEach { cmd ->
            val okSu = runCatching {
                Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor() == 0
            }.getOrDefault(false)
            if (!okSu) {
                runCatching { Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd)).waitFor() == 0 }
            }
        }
    }

    private fun focusScale(scale: Float) = View.OnFocusChangeListener { v, hasFocus ->
        v.animate().scaleX(if (hasFocus) scale else 1f)
            .scaleY(if (hasFocus) scale else 1f)
            .setDuration(120).start()
        v.isSelected = hasFocus
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (adjustingTaskbar) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    prefs.setTaskbarPosition(prefs.getTaskbarPosition() - 2)
                    applyTaskbarPosition(); return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    prefs.setTaskbarPosition(prefs.getTaskbarPosition() + 2)
                    applyTaskbarPosition(); return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK -> {
                    exitTaskbarAdjustMode(); return true
                }
            }
        }
        val moveKey = movingAppKey
        if (moveKey != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    prefs.movePinned(moveKey, -1); refreshAppsUi { focusMovingApp(moveKey) }; return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    prefs.movePinned(moveKey, 1); refreshAppsUi { focusMovingApp(moveKey) }; return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    exitMoveMode(); return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    exitMoveMode(); return true
                }
            }
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && binding.weatherOverlay.visibility == View.VISIBLE) {
            hideWeather()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && binding.volumeOverlay.visibility == View.VISIBLE) {
            hideVolumePanel()
            return true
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
        if (adjustingTaskbar) {
            exitTaskbarAdjustMode()
            return
        }
        if (movingAppKey != null) {
            exitMoveMode()
            return
        }
        if (binding.weatherOverlay.visibility == View.VISIBLE) {
            hideWeather()
            return
        }
        if (binding.volumeOverlay.visibility == View.VISIBLE) {
            hideVolumePanel()
            return
        }
        if (binding.startMenuOverlay.visibility == View.VISIBLE) {
            hideStartMenu()
        }
        // Launcher: do not leave home.
    }

    companion object {
        private const val WEATHER_REFRESH_MS = 10 * 60 * 1000L
    }
}
