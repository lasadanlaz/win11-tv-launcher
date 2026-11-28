package com.win11tv.launcher

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

object AppOptionsDialog {

    data class Option(val label: String, val action: () -> Unit)

    fun show(context: Context, title: String, options: List<Option>) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_app_options)

        val window = dialog.window
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window?.setLayout(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT
        )
        window?.setGravity(Gravity.CENTER)
        window?.setDimAmount(0.35f)

        val titleView = dialog.findViewById<TextView>(R.id.menuTitle)
        val itemsContainer = dialog.findViewById<LinearLayout>(R.id.menuItems)
        titleView.text = title

        val density = context.resources.displayMetrics.density
        val padH = (14 * density).toInt()
        val padV = (10 * density).toInt()
        val marginV = (1 * density).toInt()

        options.forEachIndexed { index, option ->
            val item = TextView(context).apply {
                text = option.label
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.win_text))
                setPadding(padH, padV, padH, padV)
                isFocusable = true
                isClickable = true
                background = context.getDrawable(R.drawable.bg_context_menu_item)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = marginV
                    bottomMargin = marginV
                }
                setOnClickListener {
                    dialog.dismiss()
                    option.action()
                }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN &&
                        (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                    ) {
                        dialog.dismiss()
                        option.action()
                        true
                    } else {
                        false
                    }
                }
            }
            itemsContainer.addView(item)
            if (index == 0) {
                item.requestFocus()
            }
        }

        dialog.show()
        // Ensure first item gets focus after show for D-pad
        itemsContainer.getChildAt(0)?.post {
            itemsContainer.getChildAt(0)?.requestFocus()
        }
    }
}
