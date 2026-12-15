# JNA and the UniFFI bindings are accessed reflectively.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class app.comicly.core.** { *; }
-dontwarn java.awt.**
