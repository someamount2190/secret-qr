# ZXing embedded scanner uses reflection-free APIs; default rules suffice.
# Keep the CaptureActivity referenced from the manifest of zxing-android-embedded.
-keep class com.journeyapps.barcodescanner.** { *; }
-keep class com.google.zxing.** { *; }
