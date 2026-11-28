package com.win11tv.launcher

import android.graphics.drawable.Drawable

data class AppItem(
    val label: String,
    val packageName: String,
    val activityName: String,
    val icon: Drawable,
    val isTvApp: Boolean = false
)
