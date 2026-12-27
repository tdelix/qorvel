package io.github.zimbrel.qorvel.ui.update

/** One step of the in-app update, as each interface draws it in its own way: what it says, and the answers to it, the most likely one first. */
class UpdateMessage(val title: String, val message: String, val actions: List<UpdateAction>, val onBack: () -> Unit)

class UpdateAction(val label: String, val onClick: () -> Unit)
