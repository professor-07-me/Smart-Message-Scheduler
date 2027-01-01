package com.smartscheduler
import org.junit.Assert.*
import org.junit.Test

class VerifyTest {
    private val pkg = "com.whatsapp"
    private val phone = "919876543210"
    private fun id(n: String) = "$pkg:id/$n"
    private fun box(text: String?, name: String? = "entry", visible: Boolean = true) =
        UiNode(name?.let(::id), text, editable = true, visible = visible)
    private fun title(t: String) = UiNode(id("conversation_contact_name"), t)
    private val send = UiNode(id("send"))
    private fun screen(vararg n: UiNode) = UiNode(children = listOf(UiNode(children = n.toList())))
    private fun check(root: UiNode, text: String = "Happy New Year", saved: String? = "Alex") =
        verifyChat(root, pkg, text, phone, saved)
    private fun reason(c: Check) = (c as Check.NotReady).reason

    @Test fun readyForMatchingChat() {
        val c = check(screen(title("Alex"), box("Happy New Year"), send))
        assertSame(send, (c as Check.Ready).send)
    }
    @Test fun numberTitleWithSpecialSpaces() =
        assertTrue(check(screen(title("\u202a+91\u00a098765\u202f43210\u202c"), box("Happy New Year"), send), saved = null) is Check.Ready)
    @Test fun invisibleAndLineEndingDifferences() =
        assertTrue(check(screen(title("Alex"), box("\u200eHi\u00a0there\nbye "), send), text = "Hi there\r\nbye") is Check.Ready)
    @Test fun emojiJoinerIsSignificant() =
        assertNotEquals(normalizeText("\uD83D\uDC68\u200D\uD83D\uDC69"), normalizeText("\uD83D\uDC68\uD83D\uDC69"))
    @Test fun oldBubbleDoesNotCountAsPreparedText() {
        val c = check(screen(title("Alex"), UiNode(id("message_text"), "Happy New Year"), box(""), send))
        assertTrue(reason(c).startsWith("Message box text differs"))
    }
    @Test fun bubbleWithoutAnyBox() =
        assertTrue(reason(check(screen(title("Alex"), UiNode(id("message_text"), "Happy New Year"), send))).startsWith("Message box not found"))
    @Test fun renamedBoxAcceptedOnlyWhenSoleEditableInAChat() {
        assertTrue(check(screen(title("Alex"), box("Happy New Year", "renamed"), send)) is Check.Ready)
        assertTrue(check(screen(box("Happy New Year", "search"), send)) is Check.NotReady)
        assertTrue(check(screen(title("Alex"), box("Happy New Year", "a"), box("x", "b"), send)) is Check.NotReady)
    }
    @Test fun hiddenBoxIgnored() =
        assertTrue(check(screen(title("Alex"), box("Happy New Year", visible = false), send)) is Check.NotReady)
    @Test fun wrongRecipient() =
        assertTrue(reason(check(screen(title("Sam"), box("Happy New Year"), send))).startsWith("Recipient"))
    @Test fun savedNameNeededForNamedChat() =
        assertTrue(reason(check(screen(title("Alex"), box("Happy New Year"), send), saved = null)).contains("Contacts"))
    @Test fun missingTitleOrSend() {
        assertTrue(reason(check(screen(box("Happy New Year"), send))).startsWith("Chat title"))
        assertTrue(reason(check(screen(title("Alex"), box("Happy New Year")))).startsWith("Send button"))
        assertTrue(check(screen(title("Alex"), box("Happy New Year"), send.copy(enabled = false))) is Check.NotReady)
    }
    @Test fun otherAppIdsRejected() =
        assertTrue(verifyChat(screen(title("Alex"), box("Happy New Year"), send), "com.whatsapp.w4b", "Happy New Year", phone, "Alex") is Check.NotReady)
    @Test fun diagnosticsHoldNoContent() {
        val r = reason(check(screen(title("Sam Secret"), box("private words"), send), text = "other"))
        assertFalse(r.contains("Secret") || r.contains("private") || r.contains("other"))
    }
    @Test fun tapNeverMeansSent() {
        assertEquals(Status.UNVERIFIED, statusAfterSendStep(true))
        assertEquals(Status.AWAITING_CONFIRMATION, statusAfterSendStep(false))
        assertTrue(Status.SENDING.canMoveTo(Status.AWAITING_CONFIRMATION))
    }
}
