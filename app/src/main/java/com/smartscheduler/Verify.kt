package com.smartscheduler

/** Plain copy of the parts of an accessibility node used for verification, so it can be unit tested. */
data class UiNode(
    val id: String? = null,
    val text: String? = null,
    val editable: Boolean = false,
    val visible: Boolean = true,
    val enabled: Boolean = true,
    val children: List<UiNode> = emptyList(),
    val source: Any? = null,
) {
    fun all(): Sequence<UiNode> = sequence { yield(this@UiNode); children.forEach { yieldAll(it.all()) } }
}

sealed class Check {
    data class Ready(val send: UiNode) : Check()
    data class NotReady(val reason: String) : Check()
}

// Direction marks only. U+200D is kept because emoji sequences depend on it.
private val BIDI = Regex("[\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069]")

fun normalizeText(s: String): String =
    s.replace(BIDI, "").replace("\r\n", "\n").replace('\r', '\n').replace('\u00a0', ' ').trim()

/**
 * Checks, in order: the message box, its text, the chat title, the send button.
 * The text is only ever read from an editable field, so chat bubbles cannot satisfy it.
 * Reasons and diagnostics never contain message text or contact names.
 */
fun verifyChat(root: UiNode, pkg: String, expected: String, phone: String, savedName: String?): Check {
    val nodes = root.all().toList()
    fun byId(name: String) = nodes.filter { it.visible && it.id == "$pkg:id/$name" }
    val titles = byId("conversation_contact_name").filter { !it.text.isNullOrBlank() }
    val editable = nodes.filter { it.visible && it.editable }
    fun fail(reason: String) = Check.NotReady(
        "$reason [box=${byId("entry").size} title=${titles.size} send=${byId("send").size} editable=${editable.size} nodes=${nodes.size}]")

    // Without the usual id, accept an editable field only if it is the sole one on a chat screen.
    val box = byId("entry").filter { it.editable }.ifEmpty { if (titles.size == 1) editable else emptyList() }
        .singleOrNull() ?: return fail("Message box not found")
    val found = normalizeText(box.text.orEmpty())
    val wanted = normalizeText(expected)
    if (found != wanted) return fail("Message box text differs (${found.length} characters, expected ${wanted.length})")
    val title = titles.singleOrNull()?.text ?: return fail("Chat title not found")
    if (!recipientMatches(title, phone, savedName))
        return fail(if (savedName == null) "Recipient could not be verified (no unique contact name; check Contacts access)"
                    else "Recipient could not be verified")
    val send = byId("send").singleOrNull()?.takeIf { it.enabled } ?: return fail("Send button not found")
    return Check.Ready(send)
}

/** State after the send step. A tap proves nothing about delivery, so this is never SENT. */
fun statusAfterSendStep(tapped: Boolean) = if (tapped) Status.UNVERIFIED else Status.AWAITING_CONFIRMATION
