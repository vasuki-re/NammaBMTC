package vasuki.nammabmtc.ui.presets

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

fun CoroutineScope.showPresetSavedSnackbar(
    snackbarHostState: SnackbarHostState,
    message: String,
) {
    launch {
        snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
    }
}

fun CoroutineScope.showPresetRemovedSnackbar(
    snackbarHostState: SnackbarHostState,
    onUndo: () -> Unit,
) {
    launch {
        val result =
            snackbarHostState.showSnackbar(
                message = "Preset removed",
                actionLabel = "Undo",
                duration = SnackbarDuration.Short,
            )
        if (result == SnackbarResult.ActionPerformed) onUndo()
    }
}
