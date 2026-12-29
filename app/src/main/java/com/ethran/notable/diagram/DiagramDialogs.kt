package com.ethran.notable.diagram

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ethran.notable.R
import com.ethran.notable.data.datastore.GlobalAppSettings
import com.ethran.notable.editor.SelectionController
import com.ethran.notable.editor.ui.toolbar.ToolbarButton
import com.ethran.notable.ui.components.EInkButton
import com.ethran.notable.ui.components.ScaledDialog
import compose.icons.FeatherIcons
import compose.icons.feathericons.Code
import compose.icons.feathericons.GitPullRequest

/** Among the selection's buttons: cleans up selected ink, or copies the Mermaid source of a selected diagram. */
@Composable
fun DiagramButton(
    selection: SelectionController,
    modifier: Modifier = Modifier,
    viewModel: DiagramViewModel = hiltViewModel(),
) {
    val selected = selection.state.selection ?: return
    val source = selected.images.singleOrNull()?.takeIf { selected.strokes.isEmpty() }?.let { viewModel.sourceOf(it.id) }
    val context = LocalContext.current
    when {
        source != null -> ToolbarButton(
            vectorIcon = FeatherIcons.Code,
            onSelect = {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("Mermaid", source))
                viewModel.showCopied()
            },
            modifier = modifier,
            contentDescription = stringResource(R.string.diagram_copy_source),
        )

        GlobalAppSettings.current.sketchToMermaid && selected.strokes.isNotEmpty() -> ToolbarButton(
            vectorIcon = FeatherIcons.GitPullRequest,
            onSelect = { viewModel.ask(selected.picture) },
            modifier = modifier,
            contentDescription = stringResource(R.string.diagram_clean_up),
        )
    }
}

/** The steps from a selected sketch to its diagram: what is sent, the wait, and the result. */
@Composable
fun DiagramDialogs(selection: SelectionController, viewModel: DiagramViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    when (val now = state) {
        CleanUpState.Closed -> Unit
        is CleanUpState.Asking -> DiagramDialog(
            message = stringResource(R.string.diagram_asking),
            picture = now.sketch,
            confirm = stringResource(R.string.diagram_send),
            onConfirm = { viewModel.send(now.sketch) },
            onClose = viewModel::close,
        )

        CleanUpState.Working -> DiagramDialog(
            message = stringResource(R.string.diagram_working),
            onClose = viewModel::close,
        )

        is CleanUpState.Ready -> DiagramDialog(
            message = stringResource(R.string.diagram_ready),
            picture = now.diagram.picture,
            confirm = stringResource(R.string.diagram_insert),
            onConfirm = { viewModel.insert(now.diagram, selection) },
            onClose = viewModel::close,
        )

        is CleanUpState.Failed -> DiagramDialog(
            message = now.message,
            confirm = stringResource(R.string.diagram_retry).takeIf { now.sketch != null },
            onConfirm = { now.sketch?.let(viewModel::send) },
            onClose = viewModel::close,
        )
    }
}

@Composable
private fun DiagramDialog(
    message: String,
    onClose: () -> Unit,
    picture: Bitmap? = null,
    confirm: String? = null,
    onConfirm: () -> Unit = {},
) {
    ScaledDialog(onDismissRequest = onClose) {
        Column(
            modifier = Modifier
                .background(Color.White)
                .border(1.dp, Color.Black)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.diagram_clean_up), fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(message, fontSize = 16.sp)
            if (picture != null) Image(
                bitmap = picture.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .border(1.dp, Color.Black)
                    .padding(8.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EInkButton(onClick = onClose) { Text(stringResource(R.string.diagram_cancel)) }
                if (confirm != null) EInkButton(onClick = onConfirm, inverted = true) { Text(confirm) }
            }
        }
    }
}
