package io.github.zimbrel.qorvel.core.model

/** What the account of a source said of the end of its subscription, stored by its name. */
enum class Subscription {
    /** No end date. */
    ENDLESS,

    /** It ends on the date it gave, then still to come. */
    ENDS,

    /** It was refused as expired. */
    EXPIRED,
}
