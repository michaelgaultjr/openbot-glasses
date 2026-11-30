package com.thegaultfamily.openbotglasses

import org.junit.Assert.*
import org.junit.Test

class AgentChoicesTest {
    @Test fun uncheckedAgentsAreExcludedWithoutDiscardingTheirNames() {
        val names=mapOf("home" to "Home Machine, House","info" to "Information Machine")
        assertEquals(mapOf("Home Machine" to "home","House" to "home"),AgentChoices.aliases(names,setOf("info")))
        assertEquals("info",AgentChoices.aliases(names,emptySet())["Information Machine"])
        assertTrue(AgentChoices.aliases(names,names.keys).isEmpty())
    }
    @Test(expected=IllegalArgumentException::class) fun ambiguousNamesAreRejected() {
        AgentChoices.aliases(mapOf("a" to "Home","b" to "home"),emptySet())
    }
    @Test fun disabledInvalidNamesDoNotBlockActiveAgents() {
        assertEquals(mapOf("Home" to "a"),AgentChoices.aliases(mapOf("a" to "Home","b" to ""),setOf("b")))
    }
}
