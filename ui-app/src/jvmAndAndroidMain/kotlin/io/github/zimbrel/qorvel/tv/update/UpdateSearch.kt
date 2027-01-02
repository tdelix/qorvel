package io.github.zimbrel.qorvel.tv.update

/** What a search asked by the user came to; [BUSY]: a step of the update is under way, nothing was checked. */
enum class UpdateSearch { OFFERED, UP_TO_DATE, NO_ANSWER, FAILED, BUSY }
