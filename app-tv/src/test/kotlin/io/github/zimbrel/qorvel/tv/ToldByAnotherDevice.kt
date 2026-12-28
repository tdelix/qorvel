package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.overlay.DEVICE_NAME
import io.github.zimbrel.qorvel.core.overlay.STOPPED_AT
import io.github.zimbrel.qorvel.core.overlay.SharedRecord

/** Leaves what the [name]d device would have told of the [record] it stopped at [stoppedAt], its row being there already. */
internal suspend fun toldByAnotherDevice(graph: AppGraph, record: SharedRecord.Resume, stoppedAt: Long, name: String) {
    val fields = graph.database.await().overlayFieldQueries
    fields.replace(record.encode(), STOPPED_AT, null, stoppedAt, stoppedAt, 0, "another-device", null, null)
    fields.replace(record.encode(), DEVICE_NAME, name, null, stoppedAt, 0, "another-device", null, null)
}
