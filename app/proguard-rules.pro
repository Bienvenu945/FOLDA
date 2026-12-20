# Keep app entry points
-keep class com.folda.launcher.FilesTileService { *; }
-keep class com.folda.launcher.HomeActivity { *; }
-keep class com.folda.launcher.MainActivity { *; }

# PDFBox-Android, Commons Compress, XZ, Junrar, ZXing
-dontwarn com.tom_roush.**
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.junrar.**
-dontwarn org.slf4j.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn javax.swing.**
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.github.junrar.** { *; }
