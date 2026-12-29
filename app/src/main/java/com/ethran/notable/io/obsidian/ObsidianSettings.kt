package com.ethran.notable.io.obsidian

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ethran.notable.R
import com.ethran.notable.data.datastore.AppSettings
import com.ethran.notable.ui.LocalSnackContext
import com.ethran.notable.ui.SnackConf
import com.ethran.notable.ui.components.SettingToggleRow
import com.ethran.notable.ui.components.SettingsDivider
import com.ethran.notable.ui.dialogs.ActionButton

/** The folder to export to, and whether to do so whenever a notebook is closed. */
@Composable
fun ObsidianSettings(settings: AppSettings, onSettingsChange: ((AppSettings) -> AppSettings) -> Unit) {
    val snacks = LocalSnackContext.current
    val notLocal = stringResource(R.string.obsidian_folder_not_local)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        val path = folderPath(tree)
        if (path == null) snacks.showOrUpdateSnack(SnackConf(text = notLocal, duration = 5000))
        else onSettingsChange { it.copy(obsidianFolder = path) }
    }
    val folder = settings.obsidianFolder
    Column {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (folder == null) stringResource(R.string.obsidian_no_folder)
                else stringResource(R.string.obsidian_folder, folder),
                style = MaterialTheme.typography.body1,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            ActionButton(text = stringResource(R.string.obsidian_choose_folder), onClick = { picker.launch(null) })
        }
        if (folder != null) SettingToggleRow(
            label = stringResource(R.string.obsidian_export_on_close),
            value = settings.obsidianExportOnClose,
            onToggle = { isChecked -> onSettingsChange { it.copy(obsidianExportOnClose = isChecked) } })
        SettingsDivider()
    }
}
