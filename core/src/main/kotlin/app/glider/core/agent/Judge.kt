package app.glider.core.agent

import app.glider.core.commands.Command
import app.glider.core.llm.LlmProvider
import app.glider.core.llm.LlmRequest
import app.glider.core.safety.Risk
import app.glider.core.screen.Element
import app.glider.core.screen.Observation

/**
 * Fast judgments beside the planner: "is the task done?" after each step that acted and, for
 * judges that can, "is this action risky?" for taps the safety gate let through. A judge can only
 * end a finished task early or add an ask; it never lets anything run that the gate would stop.
 */
interface Judge {
    val displayName: String

    /** The host that receives what the judge reads, for the disclosure. */
    val host: String

    /** A short summary when the screen shows the whole task is complete, else null. */
    suspend fun done(task: String, obs: Observation, history: List<String>): String?

    /** Whether [risk] does anything. */
    val checksRisk: Boolean get() = false

    /** What a tap the gate allowed would do, when that is risky; null when it is not. */
    suspend fun risk(task: String, cmd: Command.Acting, target: Element?, obs: Observation): Risk? = null

    fun warmUp() {}
}

/** The done check on a fast chat model, which also sees the screenshot (the default judge). */
class ChatJudge(private val provider: LlmProvider) : Judge {
    override val displayName: String get() = provider.displayName
    override val host: String get() = provider.host

    override fun warmUp() = provider.warmUp()

    override suspend fun done(task: String, obs: Observation, history: List<String>): String? {
        val reply = StringBuilder()
        val request = LlmRequest(Prompt.DONE_CHECK, Prompt.doneCheckContext(task, obs, history), obs.jpeg, maxTokens = 400)
        provider.stream(request).collect { reply.append(it) }
        return Prompt.parseDoneCheck(reply.toString())
    }
}
