# Comicly release shrinking (R8). The app talks to the Rust core through UniFFI-generated Kotlin
# that uses JNA, which reaches classes, fields and methods by reflection and from native code.

# UniFFI bindings: records, enums, errors, FFI converters, RustBuffer/RustCallStatus structures and
# the callback-interface vtables (UniffiVTableCallbackInterface*, UniffiCallbackInterface*).
-keep class app.comicly.core.** { *; }
-keep interface app.comicly.core.** { *; }

# Our implementations of core callback interfaces (EventListener, PageUpscaler…) are called from
# native code through the generated vtables; keep them whole.
-keep class * implements app.comicly.core.EventListener { *; }
-keep class * implements app.comicly.core.SearchListener { *; }
-keep class * implements app.comicly.core.ExportProgress { *; }
-keep class * implements app.comicly.core.PageUpscaler { *; }

# JNA: Native, Pointer, Structure field order, Callback dispatch and library loading.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure { <fields>; <methods>; }
-keep class * implements com.sun.jna.Callback { *; }
-keepclassmembers class * implements com.sun.jna.Library { <methods>; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**

# Generic signatures and annotations used by JNA's reflection.
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*, Exceptions

# Annotation-only references from libraries (errorprone) that don't exist on Android.
-dontwarn javax.lang.model.**
-dontwarn com.google.errorprone.annotations.**
