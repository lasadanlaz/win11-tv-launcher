package com.win11tv.launcher

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File

class ImagePickerActivity : AppCompatActivity() {

    private lateinit var adapter: ImagePickerAdapter
    private lateinit var grid: RecyclerView
    private lateinit var emptyText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_image_picker)

        grid = findViewById(R.id.imageGrid)
        emptyText = findViewById(R.id.emptyText)
        val cancel = findViewById<TextView>(R.id.btnCancel)
        cancel.setOnClickListener { setResult(Activity.RESULT_CANCELED); finish() }

        adapter = ImagePickerAdapter { entry ->
            setResult(Activity.RESULT_OK, Intent().putExtra("path", entry.path))
            finish()
        }
        val span = 4
        grid.layoutManager = GridLayoutManager(this, span)
        grid.adapter = adapter

        if (hasImagePermission()) {
            loadImages()
        } else {
            requestImagePermission()
        }
    }

    private fun hasImagePermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestImagePermission() {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE
        ActivityCompat.requestPermissions(this, arrayOf(perm), 100)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                loadImages()
            } else {
                Toast.makeText(this, "Izin akses gambar diperlukan", Toast.LENGTH_SHORT).show()
                emptyText.visibility = View.VISIBLE
            }
        }
    }

    private fun loadImages() {
        Thread {
            val images = queryImages()
            runOnUiThread {
                adapter.update(images)
                emptyText.visibility = if (images.isEmpty()) View.VISIBLE else View.GONE
                if (images.isNotEmpty()) grid.requestFocus()
            }
        }.start()
    }

    private fun queryImages(): List<ImageEntry> {
        val results = mutableListOf<ImageEntry>()
        val projection = arrayOf(
            MediaStore.Images.Media.DATA,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_MODIFIED
        )
        val sort = "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
        runCatching {
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection, null, null, sort
            )?.use { c ->
                val dataIdx = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATA)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                while (c.moveToNext()) {
                    val path = c.getString(dataIdx) ?: continue
                    val name = c.getString(nameIdx) ?: File(path).name
                    if (File(path).exists()) results.add(ImageEntry(path, name))
                }
            }
        }
        if (results.isEmpty()) {
            // Fallback scan common dirs
            val dirs = listOf(
                File("/sdcard/Pictures"),
                File("/sdcard/DCIM"),
                File("/sdcard/Download"),
                File("/sdcard")
            )
            dirs.forEach { dir -> scanDir(dir, results, 2) }
        }
        return results.distinctBy { it.path }
    }

    private fun scanDir(dir: File, out: MutableList<ImageEntry>, depth: Int) {
        if (depth < 0 || !dir.exists() || !dir.isDirectory) return
        val files = dir.listFiles() ?: return
        for (f in files.sortedByDescending { it.lastModified() }) {
            if (f.isDirectory) scanDir(f, out, depth - 1)
            else if (f.isFile && f.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp", "bmp")) {
                out.add(ImageEntry(f.absolutePath, f.name))
            }
        }
    }
}
