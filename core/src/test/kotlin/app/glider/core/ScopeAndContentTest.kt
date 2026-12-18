package app.glider.core

import app.glider.core.commands.Command
import app.glider.core.commands.CommandParser
import app.glider.core.safety.ContentFilter
import app.glider.core.safety.TaskScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScopeAndContentTest {
    @Test
    fun messageTasksInSeveralLanguages() {
        for (task in listOf(
            "message mom I'm on my way", "text Raj that I'll be late", "reply to John on WhatsApp: ok",
            "tell Priya happy birthday", "let Sam know I'm home", "send hi to the family group",
            "mummy ko message bhejo", "मम्मी को मैसेज भेजो", "envía un mensaje a Ana", "schick Paul eine Nachricht",
            "kirim pesan ke Ibu",
        )) {
            assertTrue(TaskScope.of(task).messages, task)
        }
    }

    @Test
    fun callTasksInSeveralLanguages() {
        for (task in listOf(
            "call dad", "video call Raj on WhatsApp", "ring the office", "papa ko call karo", "मम्मी को कॉल करो",
            "llama a mamá", "ligar para o João", "ruf Mama an", "telepon Ibu",
        )) {
            assertTrue(TaskScope.of(task).calls, task)
        }
    }

    @Test
    fun everydayTasksAskForNeither() {
        for (task in listOf(
            "open YouTube and play lofi music", "turn on dark mode", "set an alarm for 7", "what's on my calendar today",
            "summarize this page",
        )) {
            assertEquals(TaskScope.NONE, TaskScope.of(task), task)
        }
        assertFalse(TaskScope.of("turn on dark mode").messages)
        assertFalse(TaskScope.of("play Despacito on YouTube").calls)
    }

    @Test
    fun adultContentIsCaughtAndOrdinaryWordsAreNot() {
        for (t in listOf("find porn", "open xvideos", "search sexy videos", "show me nudes", "https://www.pornhub.com/x", "NSFW pics")) {
            assertTrue(ContentFilter.isAdult(t), t)
        }
        for (t in listOf("weather in Essex", "play Sex Education on Netflix", "nude lipstick shades", "Middlesex hospital", "xx large shirts")) {
            assertFalse(ContentFilter.isAdult(t), t)
        }
    }

    @Test
    fun askParses() {
        val r = CommandParser.parse("ask \"Which John do you mean?\"")
        assertEquals(Command.Ask("Which John do you mean?", "ask \"Which John do you mean?\""), (r as CommandParser.Result.Ok).command)
    }
}
