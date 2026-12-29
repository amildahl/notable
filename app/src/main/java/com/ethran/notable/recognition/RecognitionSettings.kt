package com.ethran.notable.recognition

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ethran.notable.R
import com.ethran.notable.data.datastore.AppSettings
import com.ethran.notable.ui.components.SelectorRow
import com.ethran.notable.ui.components.SettingToggleRow
import com.ethran.notable.ui.components.SettingsDivider

/** Not asked of the engine, which has no call for it. One that it lacks fails to start, which the settings show. */
private val LANGUAGES = listOf(
    "en_US" to "English (US)",
    "en_GB" to "English (UK)",
    "de_DE" to "Deutsch",
    "es_ES" to "Español",
    "fr_FR" to "Français",
    "it_IT" to "Italiano",
    "nl_NL" to "Nederlands",
    "pl_PL" to "Polski",
    "pt_BR" to "Português (BR)",
)

/** Shows nothing on a device that can't recognize handwriting. */
@Composable
fun RecognitionSettings(
    settings: AppSettings,
    onSettingsChange: ((AppSettings) -> AppSettings) -> Unit,
    viewModel: RecognitionViewModel = hiltViewModel(),
) {
    if (!viewModel.isAvailable) return
    val reading by viewModel.reading.collectAsStateWithLifecycle()
    Column {
        SettingToggleRow(
            label = stringResource(R.string.recognize_handwriting),
            value = settings.recognizeHandwriting,
            onToggle = { isChecked -> onSettingsChange { s -> s.copy(recognizeHandwriting = isChecked) } })
        if (!settings.recognizeHandwriting) return@Column
        SelectorRow(
            label = stringResource(R.string.recognition_language),
            options = LANGUAGES,
            value = settings.recognitionLanguage,
            onValueChange = { onSettingsChange { s -> s.copy(recognitionLanguage = it) } })
        Text(
            text = when {
                reading.failed > 0 -> stringResource(R.string.recognition_failed, reading.failed, reading.unread)
                reading.unread > 0 -> stringResource(R.string.recognition_unread, reading.unread)
                else -> stringResource(R.string.recognition_done)
            },
            style = MaterialTheme.typography.body2,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
        SettingsDivider()
    }
}
