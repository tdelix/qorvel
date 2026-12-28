package io.github.zimbrel.qorvel.core.db

import kotlin.time.Instant

/**
 * Calls [forget] when what is stored under [key] was not read by [rules], all that it depends on besides the files themselves:
 * the same file, read again, would give something else. To be called before the validators are read: those found later
 * come from a reading by these rules.
 */
internal fun QorvelDatabase.readBy(rules: String, key: String, at: Instant, forget: (former: String?) -> Unit) = transaction {
    val former = deviceSettingQueries.selectByKey(key).executeAsOneOrNull()?.value_
    if (former == rules) return@transaction
    forget(former)
    deviceSettingQueries.replace(key, rules, at.toEpochMilliseconds())
}
