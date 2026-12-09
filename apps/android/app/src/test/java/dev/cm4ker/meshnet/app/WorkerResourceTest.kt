package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.miniapps.withOwnedWorkerResource
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors

class WorkerResourceTest {
    @Test fun cancellingWorkerReleasesOnceOnOwnerDispatcher() = runBlocking {
        Executors.newSingleThreadExecutor { Thread(it, "mock-webview-main") }.asCoroutineDispatcher().use { main ->
            val started = CompletableDeferred<Unit>()
            val events = mutableListOf<String>()
            val task = launch {
                withOwnedWorkerResource(main, { Any() }, { events += "init" }, {
                    events += Thread.currentThread().name.substringBefore(" @")
                }) {
                    started.complete(Unit)
                    awaitCancellation()
                }
            }
            started.await()
            task.cancelAndJoin()
            assertTrue(task.isCancelled)
            assertEquals(listOf("init", "mock-webview-main"), events)
        }
    }

    @Test fun initializationFailureStillReleasesResource() = runBlocking {
        var released = 0
        val error = runCatching {
            withOwnedWorkerResource(Dispatchers.Unconfined, { Any() }, { error("mock setup") }, { released++ }) {
                fail("worker must not start")
            }
        }.exceptionOrNull()
        assertEquals("mock setup", error?.message)
        assertEquals(1, released)
    }
}
