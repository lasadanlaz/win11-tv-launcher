package com.win11tv.launcher

import android.graphics.BitmapFactory
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.io.File

data class ImageEntry(val path: String, val name: String)

class ImagePickerAdapter(
    private val onClick: (ImageEntry) -> Unit
) : RecyclerView.Adapter<ImagePickerAdapter.VH>() {

    private val items = mutableListOf<ImageEntry>()

    fun update(list: List<ImageEntry>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_image_picker, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.name.text = item.name
        holder.thumb.setImageBitmap(null)
        holder.thumb.tag = item.path
        loadThumb(holder.thumb, item.path)

        holder.itemView.setOnClickListener { onClick(item) }
        holder.itemView.onFocusChangeListener = View.OnFocusChangeListener { v, hasFocus ->
            v.animate().scaleX(if (hasFocus) 1.05f else 1f)
                .scaleY(if (hasFocus) 1.05f else 1f)
                .setDuration(120).start()
        }
    }

    override fun getItemCount(): Int = items.size

    private fun loadThumb(view: ImageView, path: String) {
        Thread {
            val bmp = decodeSampled(path, 240, 240)
            view.post {
                if (view.tag == path) {
                    if (bmp != null) view.setImageBitmap(bmp)
                    else view.setImageResource(R.drawable.ic_user)
                }
            }
        }.start()
    }

    private fun decodeSampled(path: String, reqW: Int, reqH: Int) = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        opts.inSampleSize = calculateInSampleSize(opts, reqW, reqH)
        opts.inJustDecodeBounds = false
        BitmapFactory.decodeFile(path, opts)
    }.getOrNull()

    private fun calculateInSampleSize(opts: BitmapFactory.Options, reqW: Int, reqH: Int): Int {
        var sample = 1
        val h = opts.outHeight
        val w = opts.outWidth
        if (h > reqH || w > reqW) {
            var halfH = h / 2
            var halfW = w / 2
            while ((halfH / sample) >= reqH && (halfW / sample) >= reqW) {
                sample *= 2
            }
        }
        return sample.coerceAtLeast(1)
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val thumb: ImageView = v.findViewById(R.id.imageThumb)
        val name: TextView = v.findViewById(R.id.imageName)
    }
}
