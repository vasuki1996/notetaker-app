package app.notetaker

import org.junit.Assert.assertEquals
import org.junit.Test

class MinutesParserTest {
    private val clean = """
SUMMARY: We agreed the launch plan.
KEY POINTS:
- Budget is tight
- Timeline is six weeks
DECISIONS:
- Ship on 15 Jan
ACTION ITEMS:
- Asha - draft the brief - Friday
""".trimIndent()

    @Test fun cleanInput() {
        val m = parseMinutes(clean)
        assertEquals("We agreed the launch plan.", m.summary)
        assertEquals(listOf("Budget is tight", "Timeline is six weeks"), m.keyPoints)
        assertEquals(listOf("Ship on 15 Jan"), m.decisions)
        assertEquals(listOf(ActionItem("Asha", "draft the brief", "Friday")), m.actions)
    }

    @Test fun boldAndHashHeadings() {
        val m = parseMinutes("## **Summary**\nShort talk.\n**Key Points**\n* One\n* Two\n# Decisions:\n- Go\n**ACTION ITEMS:**\n- Ravi - book room - Monday")
        assertEquals("Short talk.", m.summary)
        assertEquals(listOf("One", "Two"), m.keyPoints)
        assertEquals(listOf("Go"), m.decisions)
        assertEquals(listOf(ActionItem("Ravi", "book room", "Monday")), m.actions)
    }

    @Test fun numberedAndDotBullets() {
        val m = parseMinutes("KEY POINTS\n1. First\n2. Second\n\u2022 Third\nACTION ITEMS\n1. Mia - send notes - Tue")
        assertEquals(listOf("First", "Second", "Third"), m.keyPoints)
        assertEquals(listOf(ActionItem("Mia", "send notes", "Tue")), m.actions)
    }

    @Test fun missingSectionsGiveEmptyLists() {
        val m = parseMinutes("SUMMARY: Only a summary.")
        assertEquals("Only a summary.", m.summary)
        assertEquals(emptyList<String>(), m.keyPoints)
        assertEquals(emptyList<String>(), m.decisions)
        assertEquals(emptyList<ActionItem>(), m.actions)
    }

    @Test fun twoPartActionMeansOwnerAndTaskNoDue() {
        val m = parseMinutes("ACTION ITEMS:\n- Asha - draft the brief")
        assertEquals(listOf(ActionItem("Asha", "draft the brief", "not stated")), m.actions)
    }

    @Test fun plainSentenceActionHasNoOwnerNoDue() {
        val m = parseMinutes("ACTION ITEMS:\n- Someone should email the vendor")
        assertEquals(listOf(ActionItem("not stated", "Someone should email the vendor", "not stated")), m.actions)
    }

    @Test fun noneBulletsAreDropped() {
        val m = parseMinutes("DECISIONS:\n- None\nKEY POINTS:\n- not stated\n-  \n- Real point\nACTION ITEMS:\n- none")
        assertEquals(emptyList<String>(), m.decisions)
        assertEquals(listOf("Real point"), m.keyPoints)
        assertEquals(emptyList<ActionItem>(), m.actions)
    }

    @Test fun lowercaseHeadingsWithoutColon() {
        val m = parseMinutes("summary\nlower case works\nkey points\n- a\ndecisions\n- b\naction items\n- Zed - do it - Wed")
        assertEquals("lower case works", m.summary)
        assertEquals(listOf("a"), m.keyPoints)
        assertEquals(listOf("b"), m.decisions)
        assertEquals(listOf(ActionItem("Zed", "do it", "Wed")), m.actions)
    }
}
