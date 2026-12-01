package com.thegaultfamily.openbotglasses

import com.macedonga.visor.kit.protocol.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DisplaySessionTest {
    @Test fun closesAfterTwentySecondsEvenWithBackgroundRedraws()=runTest {
        var closes=0
        lateinit var display:DisplaySession
        display=DisplaySession(this){closes++;display.hide()}
        val visit=display.open()
        display.commit(visit)
        advanceTimeBy(15000)
        assertEquals(visit,display.open())
        display.stage(mapOf("done" to {}));display.commit(visit)
        advanceTimeBy(4999);runCurrent();assertEquals(0,closes)
        advanceTimeBy(1);runCurrent();assertEquals(1,closes)
    }
    @Test fun responseReopensDismissedReaderWithoutAPrompt()=runTest {
        val display=DisplaySession(this){}
        display.open();display.hide()
        display.responseArrived()
        assertTrue(display.visible)
        display.hide()
    }
    @Test fun responseGetsTwentySecondsWhenProcessingViewWasAlmostExpired()=runTest {
        var closes=0
        val display=DisplaySession(this){closes++}
        display.open();advanceTimeBy(19500)
        display.responseArrived()
        advanceTimeBy(19999);runCurrent();assertEquals(0,closes)
        advanceTimeBy(1);runCurrent();assertEquals(1,closes)
        display.hide()
    }
    @Test fun verticalPagingDoesNotReactToHorizontalSwipes() {
        assertEquals(1,readerPage(0,3,InputAction.NAV_DOWN))
        assertEquals(0,readerPage(1,3,InputAction.NAV_UP))
        assertEquals(0,readerPage(0,3,InputAction.NAV_UP))
        assertEquals(2,readerPage(2,3,InputAction.NAV_DOWN))
        assertEquals(0,readerPage(0,3,InputAction.NAV_RIGHT))
        assertEquals(1,readerPage(1,3,InputAction.NAV_LEFT))
    }
    @Test fun gestureRestartsTimeoutAndDismissalCancelsIt()=runTest {
        var closes=0
        val display=DisplaySession(this){closes++}
        display.open();advanceTimeBy(19000);display.touch()
        advanceTimeBy(19000);runCurrent();assertEquals(0,closes)
        display.hide();advanceTimeBy(2000);runCurrent();assertEquals(0,closes)
    }
    @Test fun bothDisplayedAndIncomingButtonsWorkDuringRender()=runTest {
        val display=DisplaySession(this){}
        val visit=display.open();var taps=0
        display.stage(mapOf("old-done" to {taps++}));display.commit(visit)
        display.stage(mapOf("new-reply" to {taps+=10}))
        display.take("old-done")!!.invoke()
        display.take("new-reply")!!.invoke()
        display.commit(visit)
        assertEquals(11,taps)
        assertNull(display.take("new-reply")) // duplicate delivery does not submit twice
        display.hide()
    }
    @Test fun initialSnapshotAndOurCloseEchoCannotEraseButtons()=runTest {
        val display=DisplaySession(this){}
        val visit=display.open();display.stage(mapOf("done" to {}));display.commit(visit)
        assertFalse(display.externallyClosed(false,null))
        assertFalse(display.externallyClosed(false,LayoutEnd.CLOSED))
        assertNotNull(display.take("done"))
        assertTrue(display.externallyClosed(false,LayoutEnd.BACK))
        assertTrue(display.externallyClosed(false,LayoutEnd.REPLACED))
        display.hide()
    }
    @Test fun lateRenderCannotReviveDismissedActions()=runTest {
        val display=DisplaySession(this){}
        val visit=display.open();display.stage(mapOf("reply" to {}))
        display.hide();display.commit(visit)
        assertFalse(display.visible);assertNull(display.take("reply"))
    }
    @Test fun coldDisplayStartDoesNotConsumeReadingTime()=runTest {
        var closes=0
        val display=DisplaySession(this){closes++}
        val visit=display.open()
        advanceTimeBy(6000)
        display.commit(visit)
        advanceTimeBy(19999);runCurrent();assertEquals(0,closes)
        advanceTimeBy(1);runCurrent();assertEquals(1,closes)
        display.hide()
    }
    @Test fun dismissUsesNativeIconActionRow() {
        val layout=Layout{responseActions("dismiss")}
        val row=layout.root.children.single()
        assertEquals(LayoutType.BUTTON_GROUP,row.type)
        assertEquals("Dismiss",row.children.single().text)
        assertEquals(LayoutIconName.X,row.children.single().icon)
        assertEquals(true,row.children.single().primary)
    }
}
