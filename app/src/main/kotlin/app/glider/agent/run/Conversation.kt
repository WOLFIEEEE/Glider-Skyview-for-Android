package app.glider.agent.run

import android.content.Intent
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.ui.ListenActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Glider's questions to the user during a task: the planner's `ask` opens the listening screen in
 * question mode, which says the question, listens (or lets the user type) and hands the answer back.
 */
object Conversation {
    /** A question waiting for the user. */
    data class Question(val text: String, val speak: Boolean)

    private val _question = MutableStateFlow<Question?>(null)

    /** The open question, or null; the listening screen closes itself when this turns null. */
    val question: StateFlow<Question?> = _question

    private var answer: CompletableDeferred<String?>? = null

    /** Shows and says [text], and waits for the user's answer; null when none came in [timeoutMs]. */
    suspend fun ask(service: GliderAccessibilityService, text: String, speak: Boolean, timeoutMs: Long = 90_000): String? {
        val waiting = CompletableDeferred<String?>()
        answer = waiting
        _question.value = Question(text, speak)
        try {
            service.startActivity(
                Intent(service, ListenActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(ListenActivity.EXTRA_SOURCE, "question"),
            )
            return withTimeoutOrNull(timeoutMs) { waiting.await() }
        } finally {
            // Also on Stop: the listening screen sees no question and closes.
            answer = null
            _question.value = null
        }
    }

    /** The user's answer, or null when they gave none. */
    fun answer(text: String?) {
        answer?.complete(text)
    }
}
