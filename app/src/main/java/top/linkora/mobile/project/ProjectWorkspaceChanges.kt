package top.linkora.mobile.project

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Notifies the foreground UI about project mutations made by another app surface. */
object ProjectWorkspaceChanges {
    private val _events = MutableSharedFlow<ProjectKind>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val events = _events.asSharedFlow()

    fun notifyChanged(kind: ProjectKind) {
        _events.tryEmit(kind)
    }
}
