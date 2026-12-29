package com.ethran.notable.diagram

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ethran.notable.R
import com.ethran.notable.data.datastore.AppSettings
import com.ethran.notable.ui.components.EInkButton
import com.ethran.notable.ui.components.SettingToggleRow
import com.ethran.notable.ui.components.SettingsDivider
import com.ethran.notable.utils.AppResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the settings show of the API key: never the key itself. */
data class KeyState(val isStored: Boolean = false, val error: String? = null)

@HiltViewModel
class DiagramSettingsViewModel @Inject constructor(private val key: ClaudeKey) : ViewModel() {
    private val _state = MutableStateFlow(KeyState())
    val state: StateFlow<KeyState> = _state.asStateFlow()

    init {
        val _ = viewModelScope.launch { _state.value = KeyState(isStored = key.get() != null) }
    }

    /** A blank [newKey] removes the stored one. */
    fun store(newKey: String) {
        val _ = viewModelScope.launch {
            val error = (key.set(newKey) as? AppResult.Error)?.error?.userMessage
            _state.value = KeyState(isStored = key.get() != null, error = error)
        }
    }
}

@Composable
fun DiagramSettings(
    settings: AppSettings,
    onSettingsChange: ((AppSettings) -> AppSettings) -> Unit,
    viewModel: DiagramSettingsViewModel = hiltViewModel(),
) {
    val key by viewModel.state.collectAsStateWithLifecycle()
    Column {
        SettingToggleRow(
            label = stringResource(R.string.sketch_to_mermaid),
            value = settings.sketchToMermaid,
            onToggle = { isChecked -> onSettingsChange { s -> s.copy(sketchToMermaid = isChecked) } })
        if (settings.sketchToMermaid) KeySettings(key, viewModel::store)
        SettingsDivider()
    }
}

@Composable
private fun KeySettings(key: KeyState, onStore: (String) -> Unit) {
    // Not rememberSaveable: that would write the key to the saved state of the activity, in the clear.
    val draft = remember { TextFieldState() }
    val label = stringResource(R.string.claude_api_key)
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.sketch_to_mermaid_how), style = MaterialTheme.typography.body2)
        Text(
            text = key.error ?: stringResource(if (key.isStored) R.string.claude_api_key_stored else R.string.claude_api_key),
            style = MaterialTheme.typography.body2,
        )
        BasicSecureTextField(
            state = draft,
            textStyle = MaterialTheme.typography.body2,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colors.onSurface)
                .padding(12.dp)
                // The field only draws dots: screen readers would get the plain key.
                .semantics {
                    contentDescription = label
                    editableText = AnnotatedString("•".repeat(draft.text.length))
                },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EInkButton(
                onClick = {
                    onStore(draft.text.toString())
                    draft.clearText()
                },
                enabled = draft.text.isNotBlank(),
            ) { Text(stringResource(R.string.claude_api_key_store)) }
            if (key.isStored) EInkButton(onClick = { onStore("") }) { Text(stringResource(R.string.claude_api_key_remove)) }
        }
    }
}
