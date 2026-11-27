package dev.cm4ker.meshnet.app

import android.app.Application
import dev.cm4ker.meshnet.app.session.OmmeshController

/**
 * Process-scoped holder for [OmmeshController] so active BLE/TCP/Demo radio links
 * and Rust [dev.cm4ker.meshnet.core.Session] state survive Activity configuration
 * changes (screen rotation, dark mode toggle, multi-window resize).
 */
class OmmeshApp : Application() {
    val controller: OmmeshController by lazy { OmmeshController(applicationContext) }
}
