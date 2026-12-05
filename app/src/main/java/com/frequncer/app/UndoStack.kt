package com.frequncer.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Undo / redo for the user's edits (categories, locators, pattern, kit...), up to [limit]
 * steps back. Each edit knows how to undo and redo itself.
 */
class UndoStack(private val limit: Int = 15) {
    /** [scope] groups edits that belong to one thing, e.g. "sound" for the loaded sound. */
    class Edit(val label: String, val scope: String, val undo: () -> Unit, val redo: () -> Unit)

    private val done = ArrayDeque<Edit>()
    private val undone = ArrayDeque<Edit>()

    // Observable for the buttons.
    var undoLabel by mutableStateOf<String?>(null)
        private set
    var redoLabel by mutableStateOf<String?>(null)
        private set

    /** Records an edit that has just been made. Clears the redo list. */
    fun add(label: String, scope: String = "", undo: () -> Unit, redo: () -> Unit) {
        done.addLast(Edit(label, scope, undo, redo))
        while (done.size > limit) done.removeFirst()
        undone.clear()
        refresh()
    }

    /** Makes the change with [redo] and records it. */
    fun run(label: String, scope: String = "", undo: () -> Unit, redo: () -> Unit) {
        redo()
        add(label, scope, undo, redo)
    }

    fun undo(): String? {
        val e = done.removeLastOrNull() ?: return null
        e.undo()
        undone.addLast(e)
        refresh()
        return e.label
    }

    fun redo(): String? {
        val e = undone.removeLastOrNull() ?: return null
        e.redo()
        done.addLast(e)
        refresh()
        return e.label
    }

    /** Forgets the edits of one scope (e.g. another sound was loaded, so its edits no longer apply). */
    fun clear(scope: String) {
        done.removeAll { it.scope == scope }
        undone.removeAll { it.scope == scope }
        refresh()
    }

    private fun refresh() {
        undoLabel = done.lastOrNull()?.label
        redoLabel = undone.lastOrNull()?.label
    }
}
