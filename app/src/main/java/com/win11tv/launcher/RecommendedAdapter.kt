package com.win11tv.launcher

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class RecommendedAdapter(
    private var items: List<AppItem>,
    private val onClick: (AppItem) -> Unit,
    private val onLongClick: ((AppItem) -> Boolean)? = null
) : RecyclerView.Adapter<RecommendedAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.recIcon)
        val label: TextView = view.findViewById(R.id.recLabel)
        val sub: TextView = view.findViewById(R.id.recSub)
        val root: View = view.findViewById(R.id.recItem)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_recommended, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val density = holder.icon.resources.displayMetrics.density
        val sizePx = (48 * density).toInt()
        holder.icon.setImageDrawable(CircularIconFactory.get(holder.icon.context, item, sizePx))
        holder.label.text = item.label
        holder.sub.text = "Recently added"
        holder.root.setOnClickListener { onClick(item) }
        holder.root.setOnLongClickListener { onLongClick?.invoke(item) ?: false }
        holder.root.onFocusChangeListener = View.OnFocusChangeListener { v, hasFocus ->
            v.isSelected = hasFocus
            v.animate().scaleX(if (hasFocus) 1.02f else 1f)
                .scaleY(if (hasFocus) 1.02f else 1f)
                .setDuration(120).start()
        }
    }

    override fun getItemCount(): Int = items.size

    fun update(newItems: List<AppItem>) {
        items = newItems
        notifyDataSetChanged()
    }
}
