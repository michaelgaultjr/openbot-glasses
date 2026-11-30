package com.thegaultfamily.openbotglasses
import org.junit.Assert.*
import org.junit.Test

class RouterTest {
    private val aliases=mapOf("Home Machine" to "home", "Information Machine" to "info", "Home" to "short")
    @Test fun spokenExamples(){
        assertEquals("home" to "turn on the car",Router.choose("Hey Meta, ask Home Machine to turn on the car",aliases))
        assertEquals("home" to "turn on the car",Router.choose("hey meta, home machine please turn on the car",aliases))
        assertEquals("home" to "Turn on the car!",Router.choose("Home Machine: Turn on the car!",aliases))
    }
    @Test fun quotedNameDoesNotSwitchAgents(){
        assertNull(Router.choose("Tell me what Home Machine did",aliases))
        assertEquals("home" to "ask Information Machine for the time",Router.choose("Home Machine ask Information Machine for the time",aliases))
    }
    @Test fun emptyAddressIsNotAnAction(){assertEquals("home" to "",Router.choose("Home Machine",aliases))}
    @Test fun nameNeedsWordBoundary(){assertNull(Router.strip("Home Machinery do it","Home Machine"))}
    @Test fun safeUrls(){
        listOf("https://glasses.example.com","http://10.10.100.100:8787","http://100.100.1.2:8787").forEach{Api.validateUrl(it)}
        listOf("http://example.com","https://user:password@example.com","https://example.com/path","http://192.168.999.1").forEach{
            assertThrows(IllegalArgumentException::class.java){Api.validateUrl(it)}
        }
    }
}
