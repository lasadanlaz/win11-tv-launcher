package com.win11tv.launcher

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView

class TaskbarAppAdapter(
    private var items: List<AppItem>,
    private val onClick: (AppItem) -> Unit,
    private val onLongClick: ((AppItem) -> Boolean)? = null
) : RecyclerView.Adapter<TaskbarAppAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.taskbarIcon)
        val root: View = view.findViewById(R.id.taskbarItem)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_taskbar_app, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val sizePx = (36f * holder.icon.resources.displayMetrics.density).toInt()
        holder.icon.setImageDrawable(CircularIconFactory.get(holder.icon.context, item, sizePx))
        holder.root.contentDescription = item.label
        holder.root.setOnClickListener { onClick(item) }
        holder.root.setOnLongClickListener { onLongClick?.invoke(item) ?: false }
        holder.root.onFocusChangeListener = View.OnFocusChangeListener { v, hasFocus ->
            holder.icon.animate().scaleX(if (hasFocus) 1.25f else 1f)
                .scaleY(if (hasFocus) 1.25f else 1f)
                .setDuration(120).start()
            v.isSelected = hasFocus
        }
    }

    override fun getItemCount(): Int = items.size

    fun update(newItems: List<AppItem>) {
        items = newItems
        notifyDataSetChanged()
    }
}
