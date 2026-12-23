package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.profile.PinPass

/** Whether [pass] shows the adult channels to the profile [profileId]: that of its own PIN does, but for a child's. In the transaction that reads them. */
internal fun QorvelDatabase.showsAdults(profileId: String, pass: PinPass?): Boolean =
    pass?.profileId == profileId && profileQueries.selectIsChild(profileId).executeAsOneOrNull() == false
