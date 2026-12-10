# Preserve source filenames and line numbers for readable CrashLogger & Play stacktraces
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*
-renamesourcefileattribute SourceFile

# App entrypoints, services, and isolated crash activity
-keep class com.auralis.app.AuralisApp { *; }
-keep class com.auralis.app.MainActivity { *; }
-keep class com.auralis.app.CrashReportActivity { *; }
-keep class com.auralis.app.PlaybackService { *; }
-keep class com.auralis.app.SyncService { *; }
-keep class com.auralis.app.AuralisAodDreamService { *; }
-keep class com.auralis.app.CrossfeedAudioProcessor { *; }
-keep class com.auralis.app.AuralisWidgetReceiver { *; }
-keep class com.auralis.app.AuralisSquareWidgetReceiver { *; }

# Gson models & Room entities / JSON backup DTOs
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep class com.auralis.app.Song { *; }
-keep class com.auralis.app.PlayHistory { *; }
-keep class com.auralis.app.Playlist { *; }
-keep class com.auralis.app.PlaylistSong { *; }
-keep class com.auralis.app.EqPreset { *; }
-keep class com.auralis.app.PushItem { *; }
-keep class com.auralis.app.PushRequest { *; }
-keep class com.auralis.app.BoundDevice { *; }
-keep class com.auralis.app.DiscoveredDevice { *; }
-keep class com.auralis.app.RemoteSong { *; }
-keep class com.auralis.app.SyncItem { *; }
-keep class com.auralis.app.SyncManifest { *; }
-keep class com.auralis.app.RoomManager$RoomState { *; }
-keep class com.auralis.app.DriveSyncManager$** { *; }
-keep class com.auralis.app.UpdateManager$** { *; }
-keep class com.auralis.app.AudioRouteInfo { *; }
-keep class com.auralis.app.DeviceEqProfileStore { *; }
-keep class com.auralis.app.BoundDeviceEqProfile { *; }
-keep class com.auralis.app.LrcLine { *; }
-keep class com.auralis.app.LrcWord { *; }
-keep class com.auralis.app.NetworkSourceProfile { *; }
-keep class com.auralis.app.NetworkSourceType { *; }
-keep class com.auralis.app.RemoteAudioEntry { *; }
-keep class com.auralis.app.DlnaRendererDevice { *; }

# Room & SQLite
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Media3 ExoPlayer, Session & Jellyfin FFmpeg decoder
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# JMAC Monkey's Audio (.ape) decoder (javax.sound.sampled SPI excluded safely)
-keep class davaguine.jmac.decoder.** { *; }
-keep class davaguine.jmac.info.** { *; }
-keep class davaguine.jmac.tools.** { *; }
-dontwarn javax.sound.sampled.**
-dontwarn davaguine.jmac.spi.**

# jaudiotagger constructs ID3 frame bodies reflectively by frameId
-keep class org.jaudiotagger.tag.id3.framebody.** {
    public <init>(...);
}
-keep class org.jaudiotagger.** { *; }
-dontwarn org.jaudiotagger.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**

# NanoHTTPD, OkHttp, Okio, ZXing
-keep class fi.iki.elonen.** { *; }
-dontwarn fi.iki.elonen.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-keep class com.google.zxing.** { *; }

# Glance Widgets & Android Auto
-keep class androidx.glance.** { *; }
-keep class androidx.car.app.** { *; }
-dontwarn androidx.car.app.**

# Google Play Services (Drive Auth & Nearby Connections)
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.android.gms.**
