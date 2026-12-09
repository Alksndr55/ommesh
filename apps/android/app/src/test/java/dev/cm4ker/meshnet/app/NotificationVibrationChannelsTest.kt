package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.service.MessageNotifier
import org.junit.Assert.*
import org.junit.Test

class NotificationVibrationChannelsTest {
    @Test fun listExistingPerSoundChannelsButNotSilentOrForegroundServices() {
        for (kind in listOf("direct", "chats", "nodes", "apps"))
            assertTrue(MessageNotifier.isMessageChannel(MessageNotifier.channelId(kind, "roger")))
        for (id in listOf("ommesh_dnd", "ommesh_relay", "ommesh_survey", "ommesh_messages", "unrelated"))
            assertFalse(MessageNotifier.isMessageChannel(id))
    }
}
