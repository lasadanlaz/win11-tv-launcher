package com.win11tv.launcher

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class AppGridAdapter(
    private var items: List<AppItem>,
    private val onClick: (AppItem) -> Unit,
    private val onLongClick: ((AppItem) -> Boolean)? = null
) : RecyclerView.Adapter<AppGridAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.appIcon)
        val label: TextView = view.findViewById(R.id.appLabel)
        val root: View = view.findViewById(R.id.appTile)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app_tile, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val density = holder.root.context.resources.displayMetrics.density
        val sizePx = (44 * density).toInt()
        holder.icon.setImageDrawable(CircularIconFactory.get(holder.icon.context, item, sizePx))
        holder.icon.scaleX = 1f
        holder.icon.scaleY = 1f
        holder.label.text = item.label
        holder.label.visibility = View.GONE
        holder.root.setOnClickListener { onClick(item) }
        holder.root.setOnLongClickListener { onLongClick?.invoke(item) ?: false }
        holder.root.onFocusChangeListener = View.OnFocusChangeListener { v, hasFocus ->
            val scale = if (hasFocus) 1.25f else 1f
            holder.icon.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
            holder.label.visibility = if (hasFocus) View.VISIBLE else View.GONE
            v.isSelected = hasFocus
        }
    }

    override fun getItemCount(): Int = items.size

    fun update(newItems: List<AppItem>) {
        items = newItems
        notifyDataSetChanged()
    }
}
