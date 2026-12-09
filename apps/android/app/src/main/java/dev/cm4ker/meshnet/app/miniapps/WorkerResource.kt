package dev.cm4ker.meshnet.app.miniapps

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Record ownership before configuring the WebView, including when returning from Main is cancelled. */
internal suspend fun <T : Any, R> withOwnedWorkerResource(
    dispatcher: CoroutineDispatcher,
    create: () -> T,
    initialize: T.() -> Unit,
    release: T.() -> Unit,
    run: suspend () -> R
): R {
    var owned: T? = null
    try {
        withContext(dispatcher) {
            val value = create()
            owned = value
            value.initialize()
        }
        return run()
    } finally {
        // Only synchronous disposal is non-cancellable, never the worker or its timeout.
        withContext(NonCancellable + dispatcher) { owned?.release() }
    }
}
