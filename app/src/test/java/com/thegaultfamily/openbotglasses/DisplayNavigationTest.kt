package com.thegaultfamily.openbotglasses

import com.macedonga.visor.kit.protocol.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DisplayNavigationTest {
    private fun layout()=responseLayout("Home Machine","1/2 • swipe up/down","An agent response","dismiss")
    private fun Layout.buttons():List<LayoutNode> {
        fun all(node:LayoutNode):List<LayoutNode> = (if(node.type==LayoutType.BUTTON)listOf(node)else emptyList())+node.children.flatMap(::all)
        return all(root)
    }
    @Test fun readerUsesOneMessageCardAndOnlyDismiss() {
        val view=layout()
        assertEquals(2,view.root.children.size)
        assertEquals(true,view.root.children.first().card)
        assertEquals("An agent response",view.root.children.first().children.last().text)
        assertEquals(listOf("dismiss"),view.buttons().map{it.id})
        assertEquals(LayoutIconName.X,view.buttons().single().icon)
        assertEquals("Dismiss",view.buttons().single().text)
        val navigation=DisplayNavigation()
        navigation.install(view)
        assertEquals("dismiss",navigation.selected)
        assertNull(navigation.move(1))
    }
    @Test fun pendingQuestionActionRetainsFocusedIconLabels() {
        val navigation=DisplayNavigation()
        val first=navigation.install(responseLayout("Home Machine","Question","Choose one","dismiss","answer"))
        assertEquals("dismiss",navigation.selected)
        assertEquals(listOf("Dismiss",""),first.buttons().map{it.text})
        val right=navigation.move(1)!!
        assertEquals("answer",navigation.selected)
        assertEquals(listOf("","Answer question"),right.buttons().map{it.text})
        assertEquals(listOf(false,true),right.buttons().map{it.primary==true})
        assertEquals(first.root.children[0],right.root.children[0])
        assertEquals("Dismiss",navigation.move(-1)!!.buttons()[0].text)
    }
    @Test fun selectOnInitialFocusClosesTheVisitExactlyOnce()=runTest {
        val navigation=DisplayNavigation();val display=DisplaySession(this){}
        val visit=display.open()
        display.stage(mapOf("dismiss" to {display.hide()}));display.commit(visit)
        navigation.install(layout())
        display.take(navigation.selected!!)!!.invoke()
        assertFalse(display.visible)
        assertNull(display.take("dismiss"))
        navigation.clear();assertNull(navigation.selected)
    }
    @Test fun duplicateNativeAndRawSelectDoesNotSelectNextScreen() {
        val gate=DisplayActivationGate()
        assertTrue(gate.accept(1000))
        assertFalse(gate.accept(1050))
        assertFalse(gate.accept(1010))
        assertTrue(gate.accept(1500))
    }
}
