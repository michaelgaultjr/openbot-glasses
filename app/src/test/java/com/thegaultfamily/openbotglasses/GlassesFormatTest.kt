package com.thegaultfamily.openbotglasses

import org.junit.Assert.*
import org.junit.Test

class GlassesFormatTest {
    @Test fun referenceLeavesUserRequestIntactAndFitsBridgeLimit() {
        val user="a".repeat(GlassesFormat.maxRequestLength)
        val wire=GlassesFormat.request(user)
        assertEquals(4000,wire.length)
        assertTrue(wire.endsWith("\n\n$user"))
        assertTrue(wire.contains("~/.agents/skills/glasses/SKILL.md"))
        assertEquals(wire,GlassesFormat.request(user))
    }
    @Test fun overlongOrBlankRequestIsRejectedBeforeDispatch() {
        for(text in listOf("  ","a".repeat(GlassesFormat.maxRequestLength+1))) {
            assertThrows(IllegalArgumentException::class.java){GlassesFormat.request(text)}
        }
    }
    @Test fun speaksSummaryRatherThanLongDisplayDetail() {
        val answer="The garage is closed.\n\n"+"More detail. ".repeat(100)
        assertEquals("The garage is closed.",GlassesFormat.spoken(answer))
    }
    @Test fun summaryHandlesWindowsNewlinesAndLightMarkdown() {
        assertEquals("The garage is closed. See status.",GlassesFormat.spoken("**The garage is closed.**\nSee [status](https://example.com).\r\n\r\nDetail"))
    }
    @Test fun legacyLongParagraphEndsAtCompleteSentence() {
        assertEquals("The garage is closed.",GlassesFormat.spoken("The garage is closed. "+"detail ".repeat(100)))
        assertNull(GlassesFormat.spoken("detail ".repeat(100)))
    }
    @Test fun codeTablesAndEmptyAnswersAreNotSpoken() {
        for(text in listOf("", "| Name | Value |", "```json\n{}\n```", "{\"status\":\"done\"}"))assertNull(GlassesFormat.spoken(text))
    }
    @Test fun audioOnlySummaryFitsVisorAndOmitsDetails() {
        assertEquals("Echo: Done.",GlassesFormat.readback("Echo","Done.\n\nLong details."))
        assertTrue(GlassesFormat.readback("a".repeat(300),"b".repeat(380)).length<=500)
        assertTrue(GlassesFormat.readback("Echo","| table |").contains("phone"))
    }
    @Test fun progressOnlyDescribesKnownInFlightStates() {
        assertTrue(GlassesFormat.progress("Echo","queued")!!.contains("queued"))
        assertTrue(GlassesFormat.progress("Echo","running")!!.contains("working"))
        for(status in listOf("complete","failed","unconfirmed","cancelled"))
            assertNull(GlassesFormat.progress("Echo",status))
    }
}
