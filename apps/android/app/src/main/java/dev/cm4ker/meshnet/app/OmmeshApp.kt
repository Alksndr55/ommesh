package dev.cm4ker.meshnet.app

import android.app.Application
import dev.cm4ker.meshnet.app.miniapps.MiniAppBackgroundRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import dev.cm4ker.meshnet.app.location.SurveyStore
import dev.cm4ker.meshnet.app.service.MessageNotifier
import dev.cm4ker.meshnet.app.session.AppSettingsStore
import dev.cm4ker.meshnet.app.session.DraftsStore
import dev.cm4ker.meshnet.app.session.OmmeshController
import dev.cm4ker.meshnet.app.text.LinkPreviewStore

/**
 * Process-scoped holder for [OmmeshController] so active BLE/TCP/Demo radio links
 * and Rust [dev.cm4ker.meshnet.core.Session] state survive Activity configuration
 * changes (screen rotation, dark mode toggle, multi-window resize).
 */
class OmmeshApp : Application() {
    private val miniAppScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val controller: OmmeshController by lazy {
        OmmeshController(applicationContext).also { ctrl ->
            MiniAppBackgroundRuntime.start(applicationContext, miniAppScope, ctrl)
            SurveyStore.attach(applicationContext, ctrl)
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppSettingsStore.init(this)
        DraftsStore.init(this)
        LinkPreviewStore.init(this)
        MessageNotifier.syncChannels(this)
        // Touch controller to ensure background session worker, persistent logs,
        // FollowPhoneManager, TidyRuleManager, and settings observers are initialized.
        controller
    }
}
