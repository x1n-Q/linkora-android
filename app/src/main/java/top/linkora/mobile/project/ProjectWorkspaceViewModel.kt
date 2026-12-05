package top.linkora.mobile.project

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProjectWorkspaceViewModel(application: Application) : AndroidViewModel(application) {
    private val manager = ProjectWorkspaceManager(application)
    private val _uiState = MutableStateFlow<ProjectWorkspaceState>(ProjectWorkspaceState.Preparing)

    val uiState = _uiState.asStateFlow()

    private fun publish(state: ProjectWorkspaceState): ProjectWorkspaceState {
        _uiState.value = state
        return state
    }

    init {
        restoreProject()
        viewModelScope.launch {
            ProjectWorkspaceChanges.events.collectLatest { changedKind ->
                val current = (_uiState.value as? ProjectWorkspaceState.Ready)?.workspace
                val activeChanged = manager.activeKind() == changedKind
                if (current != null && (current.kind == changedKind || activeChanged)) {
                    refreshActiveProject(current)
                }
            }
        }
    }

    private suspend fun refreshActiveProject(current: ProjectWorkspace) {
        val refreshed = runCatching {
            withContext(Dispatchers.IO) { manager.inspectActiveProject() }
        }.getOrElse { error ->
            publish(
                ProjectWorkspaceState.Ready(
                    workspace = current,
                    notice = error.message ?: "The remotely updated project could not be refreshed.",
                ),
            )
            return
        }
        publish(ProjectWorkspaceState.Ready(refreshed))
    }

    fun restoreProject() {
        publish(ProjectWorkspaceState.Preparing)
        viewModelScope.launch {
            publish(try {
                ProjectWorkspaceState.Ready(
                    withContext(Dispatchers.IO) { manager.restoreProject() },
                )
            } catch (error: Exception) {
                ProjectWorkspaceState.Error(
                    error.message ?: "The starter project could not be prepared.",
                )
            })
        }
    }

    fun prepareProject(projectId: String) {
        val kind = ProjectKind.fromId(projectId)
        publish(ProjectWorkspaceState.Preparing)
        viewModelScope.launch {
            publish(try {
                ProjectWorkspaceState.Ready(
                    withContext(Dispatchers.IO) { manager.prepareProject(kind) },
                )
            } catch (error: Exception) {
                ProjectWorkspaceState.Error(
                    error.message ?: "The ${kind.id} starter project could not be prepared.",
                )
            })
        }
    }

    fun selectProjectFolder(uri: Uri) {
        val current = (_uiState.value as? ProjectWorkspaceState.Ready)?.workspace
        viewModelScope.launch {
            publish(try {
                ProjectWorkspaceState.Ready(
                    withContext(Dispatchers.IO) { manager.selectProjectTree(uri) },
                )
            } catch (error: Exception) {
                if (current != null) {
                    ProjectWorkspaceState.Ready(
                        workspace = current,
                        notice = error.message
                            ?: "Linkora could not open that project folder.",
                    )
                } else {
                    ProjectWorkspaceState.Error(
                        error.message ?: "Linkora could not open that project folder.",
                    )
                }
            })
        }
    }

    fun updateLaunchCommand(command: String) {
        val current = (_uiState.value as? ProjectWorkspaceState.Ready)?.workspace ?: return
        viewModelScope.launch {
            publish(try {
                ProjectWorkspaceState.Ready(
                    withContext(Dispatchers.IO) { manager.updateLaunchCommand(command) },
                )
            } catch (error: Exception) {
                ProjectWorkspaceState.Ready(
                    workspace = current,
                    notice = error.message ?: "The start command is not valid.",
                )
            })
        }
    }
}
