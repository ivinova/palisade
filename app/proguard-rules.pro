# Palisade release shrinking (R8). Removes unused code and resources from AndroidX, Material and Kotlin.

# GeckoView is the browser engine: its Java side is called from native code (JNI) and through
# delegates, so it is kept whole. The size it would save is small next to its native libraries.
-keep class org.mozilla.geckoview.** { *; }
-keep interface org.mozilla.geckoview.** { *; }
-keep class org.mozilla.gecko.** { *; }
-dontwarn org.mozilla.**

# GeckoView reads its config file (App.enginePrefsFile()) with SnakeYAML. Keep SnakeYAML in its own packages:
# moved out of them, its class setup reads a null Package and Palisade crashes at startup.
# Its JavaBean support refers to java.beans, which Android doesn't have; GeckoView only parses plain maps,
# so that code never runs.
-keep class org.yaml.snakeyaml.** { *; }
-dontwarn java.beans.**

# App.autoApprove() answers GeckoView's install prompt through a dynamic proxy and reads the
# prompt's generic return type and constructor at runtime: keep that type information.
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# Google's FIDO library (passkeys) is left out of the build (app/build.gradle.kts). GeckoView's passkey
# code still refers to it, but it never runs: App.enginePrefsFile() turns the passkey API off.
-dontwarn com.google.android.gms.**
