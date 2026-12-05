# --- Komponen yang dibuat lewat refleksi / inflate XML ---
# Activity & Application sudah di-keep oleh AGP, tapi eksplisit lebih aman.
-keep class com.win11tv.launcher.MainActivity { *; }
-keep class com.win11tv.launcher.AllAppsActivity { *; }
-keep class com.win11tv.launcher.ImagePickerActivity { *; }

# Custom view di-inflate dari layout XML (activity_main.xml).
-keep class com.win11tv.launcher.VerticalVolumeBar { *; }

# Adapter RecyclerView diinstansiasi langsung, tapi jaga konstruktor & method
# yang dipanggil dari binding agar tidak dihapus.
-keepclassmembers class * extends androidx.recyclerview.widget.RecyclerView$Adapter {
    public <init>(...);
    public void onBindViewHolder(...);
    public * onCreateViewHolder(...);
}

# Refleksi hanya menyentuh kelas framework (SystemProperties, InputManager,
# PowerManager) yang tidak ikut diobfuskasi, jadi tidak perlu keep rule.

# Jangan buang info anotasi & metadata yang dibutuhkan ViewBinding/Material.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
