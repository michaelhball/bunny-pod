package com.migspod.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.migspod.R

/**
 * Ring that fills as a download receives its audio. With a null [progress] (the
 * download waits to start, or the server has not stated the audio's length) the
 * ring spins.
 */
@Composable
fun DownloadProgressRing(progress: Float?, modifier: Modifier = Modifier) {
    if (progress == null) {
        CircularProgressIndicator(modifier = modifier, strokeWidth = 2.dp)
    } else {
        CircularProgressIndicator(
            progress = { progress },
            modifier = modifier,
            strokeWidth = 2.dp,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            gapSize = 0.dp,
        )
    }
}

/** A [DownloadProgressRing] around a cross; a tap cancels the download. */
@Composable
fun CancelDownloadButton(progress: Float?, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onCancel, modifier = modifier) {
        Box(contentAlignment = Alignment.Center) {
            DownloadProgressRing(progress, Modifier.size(24.dp))
            Icon(
                Icons.Default.Close,
                contentDescription = stringResource(R.string.action_cancel_download),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}
