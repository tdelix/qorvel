package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whether the storage can do its work: the database is read, and the disk has room. For whoever watches the server; it says nothing of what is kept. */
internal fun Route.healthRoute(service: SyncService) {
    get("/health") {
        val isRead = try {
            withContext(Dispatchers.IO) { service.store.check() }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        when {
            !isRead -> call.fail(HttpStatusCode.ServiceUnavailable, "database_unreadable")
            withContext(Dispatchers.IO) { service.isDiskFull(0) } -> call.fail(HttpStatusCode.ServiceUnavailable, "storage_full")
            else -> call.respond(HttpStatusCode.NoContent)
        }
    }
}
