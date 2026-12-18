package app.glider.agent.overlay

import android.content.Context
import android.graphics.Typeface
import app.glider.agent.R
import java.io.File

/** Plus Jakarta Sans for the overlay's plain Android views, one cached Typeface per weight. */
object Fonts {
    private val cache = HashMap<Int, Typeface>()

    @Synchronized
    fun get(context: Context, weight: Int): Typeface = cache.getOrPut(weight) {
        runCatching {
            val file = File(context.cacheDir, "plus_jakarta_sans.ttf")
            if (!file.isFile) {
                context.resources.openRawResource(R.font.plus_jakarta_sans).use { input ->
                    file.outputStream().use { input.copyTo(it) }
                }
            }
            Typeface.Builder(file).setFontVariationSettings("'wght' $weight").setWeight(weight).build()
        }.getOrNull() ?: Typeface.create(Typeface.DEFAULT, weight, false)
    }
}
