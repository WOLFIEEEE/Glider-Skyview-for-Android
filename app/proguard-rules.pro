# Glider release shrinking (R8).
# The libraries Glider uses (OkHttp, kotlinx coroutines and serialization, Compose) ship their own
# rules. Glider reads JSON through JsonElement, with no reflection, so it needs no extra keeps.
# The accessibility service and activities are kept through the manifest.

# Readable stack traces. Keep app/build/outputs/mapping/release/mapping.txt for every release
# you publish, to decode crash reports from that version.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
