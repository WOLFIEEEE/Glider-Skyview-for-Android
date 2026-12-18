package app.glider.core

import app.glider.core.llm.AnthropicProvider
import app.glider.core.llm.GeminiProvider
import app.glider.core.llm.LlmException
import app.glider.core.llm.OpenAiCompatibleProvider
import app.glider.core.llm.ProviderConfig
import app.glider.core.llm.ProviderFactory
import app.glider.core.llm.ProviderKind
import app.glider.core.llm.SseEvent
import app.glider.core.llm.SseParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ProviderParsingTest {
    @Test
    fun sseParserJoinsDataAndSkipsComments() {
        val p = SseParser()
        val lines = listOf(": ping", "event: content_block_delta", "data: {\"a\":1}", "", "data: x", "data: y", "")
        val events = lines.mapNotNull { p.feedLine(it) }
        assertEquals(listOf(SseEvent("content_block_delta", "{\"a\":1}"), SseEvent(null, "x\ny")), events)
    }

    @Test
    fun anthropicTextDeltasRefusalsAndErrors() {
        fun ev(type: String, data: String) = SseEvent(type, data)
        assertEquals(
            "tap #1",
            AnthropicProvider.textOf(ev("content_block_delta", """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"tap #1"}}""")),
        )
        assertNull(AnthropicProvider.textOf(ev("content_block_delta", """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":""}}""")))
        assertNull(AnthropicProvider.textOf(ev("message_stop", """{"type":"message_stop"}""")))
        assertFailsWith<LlmException> {
            AnthropicProvider.textOf(ev("message_delta", """{"type":"message_delta","delta":{"stop_reason":"refusal"}}"""))
        }
        val err = assertFailsWith<LlmException> {
            AnthropicProvider.textOf(ev("error", """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"""))
        }
        assertEquals(true, err.retryable)
    }

    @Test
    fun openAiChunks() {
        assertEquals("tap", OpenAiCompatibleProvider.textOf("""{"choices":[{"delta":{"content":"tap"}}]}"""))
        assertNull(OpenAiCompatibleProvider.textOf("""{"choices":[{"delta":{"role":"assistant"}}]}"""))
        assertNull(OpenAiCompatibleProvider.textOf("""{"choices":[{"delta":{"content":null}}]}"""))
        assertFailsWith<LlmException> { OpenAiCompatibleProvider.textOf("""{"error":{"message":"bad key"}}""") }
    }

    @Test
    fun geminiChunksSkipThoughts() {
        assertEquals(
            "home",
            GeminiProvider.textOf("""{"candidates":[{"content":{"parts":[{"text":"plan","thought":true},{"text":"home"}]}}]}"""),
        )
        assertNull(GeminiProvider.textOf("""{"candidates":[{"finishReason":"STOP"}]}"""))
    }

    @Test
    fun factoryNeedsKeysExceptLocalAndDemo() {
        assertFailsWith<LlmException> { ProviderFactory.create(ProviderConfig(ProviderKind.ANTHROPIC, "", null, "")) }
        val local = ProviderFactory.create(ProviderConfig(ProviderKind.OLLAMA, "qwen3-vl", null, "http://10.0.0.2:11434/v1"))
        assertEquals("10.0.0.2", local.host)
        assertEquals("Anthropic (claude-haiku-5-5)", ProviderFactory.create(ProviderConfig(ProviderKind.ANTHROPIC, "", "sk-ant-test-key-123", "")).displayName)
    }
}

class ProviderSafetyTest {
    @Test
    fun httpOnlyOnYourOwnNetwork() {
        assertFailsWith<LlmException> {
            ProviderFactory.create(ProviderConfig(ProviderKind.COMPATIBLE, "m", "secret-key-123", "http://api.example.com/v1"))
        }
        ProviderFactory.create(ProviderConfig(ProviderKind.OLLAMA, "m", null, "http://192.168.1.20:11434/v1"))
        ProviderFactory.create(ProviderConfig(ProviderKind.OLLAMA, "m", null, "http://100.101.5.6:11434/v1"))
        ProviderFactory.create(ProviderConfig(ProviderKind.COMPATIBLE, "m", "k", "https://api.example.com/v1"))
    }
}

class FastModelTest {
    private fun body(model: String) = app.glider.core.llm.AnthropicProvider(model, "sk-test-key-1234").body(
        app.glider.core.llm.LlmRequest("system", "text", null),
    )

    @Test
    fun thinkingIsOffWhereTheModelAllowsIt() {
        val haiku = body("claude-haiku-5-5")
        assertEquals("disabled", haiku["thinking"]!!.toString().substringAfter("\"type\":\"").substringBefore("\""))
        assertEquals("""{"effort":"low"}""", haiku["output_config"].toString())
        assertNull(haiku["fallbacks"])

        val sonnet = body("claude-sonnet-5-5")
        assertEquals("""{"type":"between_tools"}""", sonnet["thinking"].toString())

        val opus = body("claude-opus-5-5")
        assertNull(opus["thinking"], "Opus 5.5 always thinks: sending a thinking setting would be refused")
        assertEquals("\"default\"", opus["fallbacks"].toString())
        assertNull(opus["temperature"])
    }

    @Test
    fun defaultsAreFastAndLocalServersGetNoDoneCheck() {
        assertEquals("claude-haiku-5-5", ProviderKind.ANTHROPIC.defaultModel)
        assertEquals("anthropic/claude-haiku-5.5", ProviderKind.OPENROUTER.defaultModel)
        val checker = ProviderFactory.doneChecker(ProviderConfig(ProviderKind.ANTHROPIC, "claude-opus-5-5", "sk-ant-test-key-123", ""))
        assertEquals("Anthropic (claude-haiku-5-5)", checker?.displayName)
        assertNull(ProviderFactory.doneChecker(ProviderConfig(ProviderKind.OLLAMA, "m", null, "http://10.0.0.2:11434/v1")))
        assertNull(ProviderFactory.doneChecker(ProviderConfig(ProviderKind.DEMO, "", null, "")))
    }

    @Test
    fun doneCheckReplies() {
        assertEquals("Dark mode is on", app.glider.core.agent.Prompt.parseDoneCheck("YES Dark mode is on"))
        assertEquals("sent.", app.glider.core.agent.Prompt.parseDoneCheck("yes: sent."))
        assertEquals("Done.", app.glider.core.agent.Prompt.parseDoneCheck("**YES**"))
        assertNull(app.glider.core.agent.Prompt.parseDoneCheck("NO"))
        assertNull(app.glider.core.agent.Prompt.parseDoneCheck("Yesterday's message is open"))
        assertNull(app.glider.core.agent.Prompt.parseDoneCheck(""))
    }
}
