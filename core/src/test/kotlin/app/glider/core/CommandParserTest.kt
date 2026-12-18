package app.glider.core

import app.glider.core.commands.Command
import app.glider.core.commands.CommandParser
import app.glider.core.commands.CommandParser.Result
import app.glider.core.commands.Direction
import app.glider.core.commands.GlobalAction
import app.glider.core.commands.LineSplitter
import app.glider.core.commands.Target
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class CommandParserTest {
    private fun ok(line: String): Command = assertIs<Result.Ok>(CommandParser.parse(line), line).command

    @Test
    fun tapsByElementAndPoint() {
        assertEquals(Target.Ref(4), (ok("tap #4") as Command.Tap).at)
        assertEquals(Target.Point(120, 450), (ok("tap 120 450") as Command.Tap).at)
        assertEquals(Target.Point(120, 451), (ok("click (120.2, 450.6)") as Command.Tap).at)
        assertEquals(Target.Ref(7), (ok("press #7 \"Search\"") as Command.Tap).at)
        assertIs<Command.LongPress>(ok("long press #3"))
        assertIs<Command.DoubleTap>(ok("double tap 10 20"))
    }

    @Test
    fun toleratesBulletsBackticksAndSmartQuotes() {
        assertIs<Command.Tap>(ok("- tap #1"))
        assertIs<Command.Tap>(ok("2. tap #1"))
        assertIs<Command.Tap>(ok("`tap #1`"))
        assertEquals("hello", (ok("type “hello”") as Command.Type).text)
        assertEquals(Result.Skip, CommandParser.parse("```"))
        assertEquals(Result.Skip, CommandParser.parse("   "))
    }

    @Test
    fun typeKeepsEscapesAndTarget() {
        val t = ok("""type #12 "line one\nsaid \"hi\"" """) as Command.Type
        assertEquals(12, t.element)
        assertEquals("line one\nsaid \"hi\"", t.text)
        val plain = ok("type hello world") as Command.Type
        assertEquals(null, plain.element)
        assertEquals("hello world", plain.text)
    }

    @Test
    fun globalsAndAliases() {
        assertEquals(GlobalAction.BACK, (ok("back") as Command.Global).action)
        assertEquals(GlobalAction.BACK, (ok("go back") as Command.Global).action)
        assertEquals(GlobalAction.BACK, (ok("press back") as Command.Global).action)
        assertEquals(GlobalAction.HOME, (ok("home") as Command.Global).action)
        assertEquals(GlobalAction.QUICK_SETTINGS, (ok("quick settings") as Command.Global).action)
        assertIs<Command.Enter>(ok("press enter"))
        assertIs<Command.Enter>(ok("enter"))
    }

    @Test
    fun scrollSwipeWaitOpenDone() {
        val s = ok("scroll down #9") as Command.Scroll
        assertEquals(Direction.DOWN, s.direction)
        assertEquals(9, s.element)
        assertEquals(Direction.UP, (ok("scroll #2 up") as Command.Scroll).direction)
        val sw = ok("swipe 500 1500 500 400 250") as Command.Swipe
        assertEquals(listOf(500, 1500, 500, 400), listOf(sw.x1, sw.y1, sw.x2, sw.y2))
        assertEquals(250, sw.durationMs)
        assertEquals(10_000, (ok("wait 99999") as Command.Wait).ms)
        assertEquals(2_000, (ok("wait 2s") as Command.Wait).ms)
        assertEquals("WhatsApp", (ok("open \"WhatsApp\"") as Command.Open).target)
        assertEquals("https://example.com", (ok("open https://example.com") as Command.Open).target)
        assertEquals("sent", (ok("done \"sent\"") as Command.Done).summary)
        assertEquals("", (ok("done") as Command.Done).summary)
    }

    @Test
    fun errorsAreReportedNotGuessed() {
        assertIs<Result.Error>(CommandParser.parse("tap the blue button"))
        assertIs<Result.Error>(CommandParser.parse("swipe 1 2 3"))
        assertIs<Result.Error>(CommandParser.parse("scroll sideways"))
        assertIs<Result.Error>(CommandParser.parse("I will now open WhatsApp"))
        assertIs<Result.Error>(CommandParser.parse("clear"))
    }

    @Test
    fun splitterEmitsLinesAsTheyComplete() {
        val s = LineSplitter()
        assertEquals(emptyList(), s.feed("tap #"))
        assertEquals(listOf("tap #1"), s.feed("1\nty"))
        assertEquals(listOf("type \"a\""), s.feed("pe \"a\"\ndone"))
        assertEquals("done", s.finish())
        assertEquals(null, s.finish())
    }
}
