package com.win11tv.launcher

/**
 * Ringkasan app yang ditampilkan launcher.
 *
 * Catatan memori: tidak lagi menyimpan [android.graphics.drawable.Drawable] icon,
 * karena icon sistem bisa memakan beberapa MB untuk puluhan app. Icon dimuat
 * sesuai kebutuhan oleh [CircularIconFactory] dan di-cache dalam bentuk bitmap
 * kecil. [iconOverrideRes] hanya berisi resource id pilihan user (0 = default).
 */
data class AppItem(
    val label: String,
    val packageName: String,
    val activityName: String,
    val isTvApp: Boolean = false,
    val iconOverrideRes: Int = 0
)
