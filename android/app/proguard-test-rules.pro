# R8 rules for the instrumented test APK of the "minified" build type. Keep all test code and test
# libraries (the runner finds tests by reflection); R8 still applies the app's mapping so test code
# calls the shrunk app correctly.
-dontshrink
-dontoptimize
-dontwarn javax.lang.model.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn org.junit.**
-dontwarn org.hamcrest.**
-dontwarn androidx.test.**
