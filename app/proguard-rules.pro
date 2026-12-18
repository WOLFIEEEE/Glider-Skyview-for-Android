# Glider release shrinking (R8).
# The libraries Glider uses (OkHttp, kotlinx coroutines and serialization, Compose) ship their own
# rules. Glider reads JSON through JsonElement, with no reflection, so it needs no extra keeps.
# The accessibility service and activities are kept through the manifest.

# Readable stack traces. Keep app/build/outputs/mapping/release/mapping.txt for every release
# you publish, to decode crash reports from that version.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# LiteRT-LM (on-phone model): its native code calls back into these classes, and it reads some
# of them with Gson and Kotlin reflection, so R8 must not rename or remove them.
-keep class com.google.ai.edge.litertlm.** { *; }
-keepclassmembers class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**

# Vosk calls its native library through JNA direct mapping, which finds functions by method name.
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { public *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
