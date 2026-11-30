package com.thegaultfamily.openbotglasses

import com.macedonga.visor.kit.protocol.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DisplayNavigationTest {
    private fun layout()=Layout {
        padding=20;text("An agent response")
        responseActions("done","reply")
        buttons {button("next","Next")}
    }
    private fun Layout.buttons():List<LayoutNode> {
        fun all(node:LayoutNode):List<LayoutNode> = (if(node.type==LayoutType.BUTTON)listOf(node)else emptyList())+node.children.flatMap(::all)
        return all(root)
    }
    @Test fun nativeIconRowShowsOnlyFocusedLabel() {
        val navigation=DisplayNavigation()
        val first=navigation.install(layout())
        assertEquals("done",navigation.selected)
        assertEquals(LayoutIconName.CHECKMARK,first.buttons()[0].icon)
        assertEquals(LayoutIconName.ARROW_U_LEFT,first.buttons()[1].icon)
        assertEquals(listOf("Done","","Next"),first.buttons().map{it.text})
        val right=navigation.move(1)!!
        assertEquals("reply",navigation.selected)
        assertEquals(listOf("","Reply","Next"),right.buttons().map{it.text})
        assertEquals(listOf(false,true,false),right.buttons().map{it.primary==true})
        assertEquals(first.root.children[0],right.root.children[0])
        assertEquals("Done",navigation.move(-1)!!.buttons()[0].text)
    }
    @Test fun selectAfterOneRightSwipeInvokesReplyExactlyOnce()=runTest {
        val navigation=DisplayNavigation();val display=DisplaySession(this){}
        var replies=0;var dones=0
        val visit=display.open()
        display.stage(mapOf("done" to {dones++},"reply" to {replies++}))
        display.commit(visit);navigation.install(layout())
        navigation.move(1)
        display.take(navigation.selected!!)!!.invoke()
        assertEquals(1,replies);assertEquals(0,dones)
        assertNull(display.take("reply"))
        display.hide()
    }
    @Test fun selectOnInitialFocusClosesTheVisit()=runTest {
        val navigation=DisplayNavigation();val display=DisplaySession(this){}
        val visit=display.open()
        display.stage(mapOf("done" to {display.hide()}));display.commit(visit)
        navigation.install(Layout{responseActions("done")})
        display.take(navigation.selected!!)!!.invoke()
        assertFalse(display.visible)
        assertFalse(display.hasAction("done"))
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
