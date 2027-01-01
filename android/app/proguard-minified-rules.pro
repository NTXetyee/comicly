# Only for the "minified" test build type (not release). The instrumented test APK takes some
# libraries from the app APK instead of bundling them; keep those whole so the test runner and
# Compose test APIs work. The app's own code (and the UniFFI/JNA rules) is shrunk as in release.
-keep class androidx.tracing.** { *; }
-keep class androidx.compose.ui.** { *; }
-keep class androidx.compose.runtime.** { *; }
-keep class androidx.compose.foundation.** { *; }
-keep class androidx.activity.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.core.** { *; }
-keep class androidx.collection.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class kotlin.** { *; }
# UpscaleOutputTest runs the engines directly.
-keep class app.comicly.upscale.** { *; }
# BrowserCheckDeviceTest opens a WebView of its own.
-keep class app.comicly.ui.browser.BrowserCheckKt { *; }
-keep class app.comicly.tracking.TokenStore { *; }
-keep class app.comicly.tracking.KeystoreCipher { *; }
