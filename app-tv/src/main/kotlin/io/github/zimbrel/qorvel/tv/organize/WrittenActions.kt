package io.github.zimbrel.qorvel.tv.organize

/** The entries whose gesture [GestureWriter] knows; adding to a personal group goes without saying. */
internal val GestureWriter.Companion.ACTIONS: Set<MenuAction> get() = WRITTEN

private val WRITTEN: Set<MenuAction> = setOf(
    MenuAction.ADD_FAVOURITE, MenuAction.REMOVE_FAVOURITE, MenuAction.REMOVE_FROM_RECENT, MenuAction.REMOVE_FROM_GROUP,
    MenuAction.HIDE_CHANNEL, MenuAction.HIDE_GROUP, MenuAction.HIDE_COUNTRY, MenuAction.HIDE_THEME,
    MenuAction.HIDDEN_ITEMS, MenuAction.MOVE, MenuAction.NEW_GROUP, MenuAction.RENAME_GROUP, MenuAction.DELETE_GROUP,
    MenuAction.RENAME, MenuAction.CHANGE_LOGO, MenuAction.SEPARATE_VARIANT, MenuAction.REGROUP_VARIANTS, MenuAction.SELECT_MANY,
    MenuAction.ADD_TO_PLAYLIST, MenuAction.REMOVE_FROM_PLAYLIST, MenuAction.NEW_PLAYLIST, MenuAction.RENAME_PLAYLIST, MenuAction.FIRST_NUMBER, MenuAction.DELETE_PLAYLIST,
)
