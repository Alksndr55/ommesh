package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.service.MessageNotifier
import dev.cm4ker.meshnet.app.service.RadioChatRequest
import dev.cm4ker.meshnet.app.service.RadioChatRequest.Route
import org.junit.Assert.*
import org.junit.Test

class RadioChatRequestTest {
    @Test fun channelZeroDoesNotNavigateToTheSameSlotOnAnotherRadio() {
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        assertNotEquals(MessageNotifier.conversationTag(a, "ch:0"), MessageNotifier.conversationTag(b, "ch:0"))
        val req = RadioChatRequest(1, "ch:0", a)
        assertEquals(Route.WAIT, req.route(""))
        assertEquals(Route.WRONG_RADIO, req.route(b))
        assertEquals(Route.OPEN, req.route(a.uppercase()))
    }

    @Test fun anUnscopedOldNotificationIsNotTreatedLikeDirectShare() {
        assertEquals(Route.WRONG_RADIO, RadioChatRequest(1, "ch:0", "").route("radio"))
        assertEquals(Route.OPEN, RadioChatRequest(2, "ch:0", null).route("radio"))
    }
}
