package app.glider.core

import app.glider.core.commands.CallVia
import app.glider.core.commands.Command
import app.glider.core.commands.CommandParser
import app.glider.core.commands.Contact
import app.glider.core.commands.MessageVia
import app.glider.core.people.ContactMatcher
import app.glider.core.people.ContactMatcher.Match
import app.glider.core.people.Transliterate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PeopleTest {
    private fun c(name: String, vararg nick: String) = Contact(name.lowercase().replace(' ', '_'), name, nick.toList())

    private val book = listOf(
        c("Mummy Jio"), c("Mummy Office"), c("Papa Ji"), c("Pappu"), c("Rahul Sharma", "beta"),
        c("Rahul Verma"), c("Suresh Kumar"), c("Ramesh"), c("Mamta Aunty"), c("Dr Mehta"), c("Amma"),
    )

    private fun found(query: String, contacts: List<Contact> = book): String =
        assertIs<Match.Found>(ContactMatcher.match(query, contacts), query).contact.name

    private fun several(query: String, contacts: List<Contact> = book): List<String> =
        assertIs<Match.Several>(ContactMatcher.match(query, contacts), query).contacts.map { it.name }

    @Test
    fun indianScriptsAreSpelledInLatin() {
        assertEquals("mammii", Transliterate.toLatin("मम्मी"))
        assertEquals("raahul", Transliterate.toLatin("राहुल"))
        assertEquals("paapaa", Transliterate.toLatin("पापा"))
        assertEquals("ammaa", Transliterate.toLatin("அம்மா")) // Tamil
        assertEquals("rahul", Transliterate.toLatin("রাহুল").replace("aa", "a")) // Bengali
        assertEquals("Call 5", Transliterate.toLatin("Call 5"))
    }

    @Test
    fun aClearNameIsFound() {
        assertEquals("Papa Ji", found("papa"))
        assertEquals("Papa Ji", found("पापा"))
        assertEquals("Rahul Sharma", found("Rahul Sharma"))
        assertEquals("Rahul Sharma", found("राहुल शर्मा"))
        assertEquals("Suresh Kumar", found("suresh"))
        assertEquals("Ramesh", found("Ramesh"))
        assertEquals("Dr Mehta", found("Mehta ji"))
        assertEquals("Amma", found("அம்மா"))
        assertEquals("Mamta Aunty", found("ममता"))
    }

    @Test
    fun aSavedNicknameWins() {
        assertEquals("Rahul Sharma", found("beta"))
        assertEquals("Rahul Sharma", found("Beta"))
    }

    @Test
    fun severalCloseNamesAreOfferedAsChoices() {
        assertEquals(listOf("Mummy Jio", "Mummy Office"), several("mummy").sorted())
        assertEquals(listOf("Mummy Jio", "Mummy Office"), several("मम्मी").sorted())
        assertEquals(listOf("Rahul Sharma", "Rahul Verma"), several("Rahul").sorted())
        assertTrue(several("raahul").size == 2)
    }

    @Test
    fun aSpellingDifferenceStillFinds() {
        val one = listOf(c("Mummy"), c("Papa"), c("Vicky"))
        assertEquals("Mummy", found("mummy", one))
        assertEquals("Mummy", found("मम्मी", one))
        assertEquals("Mummy", found("mumy", one))
        assertEquals("Vicky", found("Vikki", one))
        assertEquals("Vicky", found("विक्की", one))
    }

    @Test
    fun strangersAreNotMatched() {
        assertEquals(Match.None, ContactMatcher.match("Kavita", book))
        assertEquals(Match.None, ContactMatcher.match("doctor", listOf(c("Deepak"))))
        assertEquals(Match.None, ContactMatcher.match("", book))
        assertEquals(Match.None, ContactMatcher.match("mummy", emptyList()))
    }

    @Test
    fun callAndMessageCommandsParse() {
        fun parse(line: String) = (CommandParser.parse(line) as CommandParser.Result.Ok).command
        assertEquals(Command.Call("Mummy", false, null, "call \"Mummy\""), parse("call \"Mummy\""))
        assertEquals(Command.Call("Mummy", true, null, "video call \"Mummy\""), parse("video call \"Mummy\""))
        assertEquals(CallVia.WHATSAPP, (parse("call \"Papa\" whatsapp") as Command.Call).via)
        assertEquals(CallVia.PHONE, (parse("call \"Papa\" phone") as Command.Call).via)
        val m = parse("message \"Rahul\" \"Reached home\" sms") as Command.Message
        assertEquals(Triple("Rahul", "Reached home", MessageVia.SMS), Triple(m.name, m.text, m.via))
        assertIs<CommandParser.Result.Error>(CommandParser.parse("call"))
        assertIs<CommandParser.Result.Error>(CommandParser.parse("message \"Rahul\""))
    }
}
