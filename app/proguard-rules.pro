# Palisade release shrinking (R8). Removes unused code and resources from AndroidX, Material and Kotlin.

# GeckoView is the browser engine: its Java side is called from native code (JNI) and through
# delegates, so it is kept whole. The size it would save is small next to its native libraries.
-keep class org.mozilla.geckoview.** { *; }
-keep interface org.mozilla.geckoview.** { *; }
-keep class org.mozilla.gecko.** { *; }
-dontwarn org.mozilla.**

# App.autoApprove() answers GeckoView's install prompt through a dynamic proxy and reads the
# prompt's generic return type and constructor at runtime: keep that type information.
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
