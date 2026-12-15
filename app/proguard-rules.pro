# Shrink only: names stay as they are (reflection, app_process, logs) and nothing is optimized.
-dontobfuscate
-dontoptimize

# Started by name through the TV's ADB: app_process ... io.freemytv.BtTool
-keep class io.freemytv.BtTool { public static void main(java.lang.String[]); }

# Looked up by name or read by reflection
-keep class io.freemytv.CvteApi { *; }
-keep class io.freemytv.CvteSources { *; }
-keep class io.freemytv.Config { *; }

# FFmpeg decoder (JNI) and Media3: their own consumer rules apply; kept here as well
-keep class org.jellyfin.media3.** { *; }
-keepclasseswithmembernames class * { native <methods>; }
-dontwarn org.jellyfin.**
