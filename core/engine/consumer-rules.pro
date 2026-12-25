# JNA and the UniFFI bindings are reached from native code by name and reflection (as upstream Zajil keeps them).
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class io.github.motalim_ai.zajil.engine.** { *; }
-dontwarn java.awt.**
# rustls-platform-verifier's Kotlin half is called from Rust through JNI only.
-keep, includedescriptorclasses class org.rustls.platformverifier.** { *; }
