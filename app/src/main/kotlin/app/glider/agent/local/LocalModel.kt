package app.glider.agent.local

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import kotlin.math.ceil

/**
 * The models Glider can run on the phone: Gemma 4 from Google's litert-community on Hugging Face
 * (Apache 2.0, not gated). Each download is pinned to one published revision and checked against
 * its SHA-256 before it is used.
 */
enum class LocalModel(
    /** The model id Glider stores in its settings. */
    val id: String,
    val title: String,
    val fileName: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    /** Below this much memory it may run out of memory or be very slow. */
    val minimumRamGb: Int,
    /** With this much memory it runs well. */
    val recommendedRamGb: Int,
    val note: String,
) {
    E2B(
        id = "gemma-4-e2b",
        title = "Gemma 4 E2B",
        fileName = "gemma-4-E2B-it.litertlm",
        url = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/" +
            "c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm",
        sizeBytes = 2_481_831_936,
        sha256 = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415",
        minimumRamGb = 6,
        recommendedRamGb = 8,
        note = "Faster. Recommended.",
    ),
    E4B(
        id = "gemma-4-e4b",
        title = "Gemma 4 E4B",
        fileName = "gemma-4-E4B-it.litertlm",
        url = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/" +
            "b36a48015f01c40eb6f973fc4dd3b7e67d1f734e/gemma-4-E4B-it.litertlm",
        sizeBytes = 3_486_040_064,
        sha256 = "5fe10535721076d52470ace26f54952b1648fbbaf5e56f707e5432a74dc5bd1d",
        minimumRamGb = 8,
        recommendedRamGb = 12,
        note = "Smarter, about twice as slow.",
    ),
    ;

    /** "2.5 GB". */
    val sizeText: String get() = "%.1f GB".format(sizeBytes / 1e9)

    companion object {
        fun of(id: String): LocalModel = entries.firstOrNull { it.id == id } ?: E2B
    }
}

/** What the phone has, for the check before a download. */
data class PhoneCheck(
    /** Memory as phones are sold (8 GB), rounded up from what Android reports. */
    val ramGb: Int,
    val freeBytes: Long,
    val is64Bit: Boolean,
) {
    enum class Fit { GOOD, SLOW, TOO_WEAK }

    fun fit(model: LocalModel): Fit = when {
        !is64Bit || ramGb < model.minimumRamGb -> Fit.TOO_WEAK
        ramGb < model.recommendedRamGb -> Fit.SLOW
        else -> Fit.GOOD
    }

    /** Room for the download, with half a gigabyte to spare. */
    fun hasRoomFor(model: LocalModel): Boolean = freeBytes > model.sizeBytes + 500_000_000

    val freeText: String get() = "%.1f GB".format(freeBytes / 1e9)

    companion object {
        fun of(context: Context): PhoneCheck {
            val info = ActivityManager.MemoryInfo()
            context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val free = runCatching { StatFs(dir.path).availableBytes }.getOrDefault(0L)
            val abis = Build.SUPPORTED_64_BIT_ABIS.toSet()
            return PhoneCheck(
                ramGb = ceil(info.totalMem / 1_073_741_824.0).toInt(),
                freeBytes = free,
                is64Bit = "arm64-v8a" in abis || "x86_64" in abis,
            )
        }
    }
}
