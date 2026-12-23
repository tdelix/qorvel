package io.github.zimbrel.qorvel.server.sync

import io.ktor.server.routing.Route
import io.ktor.server.routing.route

/** The routes of `spec/api/sync-v1.yaml` that the server answers so far. */
fun Route.syncRoutes(service: SyncService) {
    route("/api/v1") {
        vaultRoutes(service)
        recoveryRoutes(service)
        deviceRoutes(service)
        journalRoutes(service)
        keyringRoutes(service)
        snapshotRoutes(service)
        blobRoutes(service)
        changesRoute(service)
        pairingRoutes(service)
        healthRoute(service)
    }
}
