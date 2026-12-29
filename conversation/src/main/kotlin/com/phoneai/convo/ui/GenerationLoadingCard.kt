package com.phoneai.convo.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

@Composable
fun GenerationLoadingCard(
    onStop: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    statusText: String = "",
) {
    val displayStatus = statusText.ifBlank { tr("AI 正在生成...", "Generating...") }
    val spinnerSize = if (compact) 12.dp else 14.dp
    val buttonHeight = if (compact) 30.dp else 32.dp
    val horizontalPadding = if (compact) 10.dp else 12.dp
    val verticalPadding = if (compact) 6.dp else 8.dp
    val maxWidth = if (compact) 320.dp else 360.dp
    val minWidth = if (compact) 220.dp else 260.dp
    val corner = if (compact) 14.dp else 20.dp

    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = if (compact) 2.dp else 4.dp),
        horizontalArrangement = Arrangement.Start,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(corner),
            tonalElevation = 1.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.widthIn(min = minWidth, max = maxWidth),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = horizontalPadding, vertical = verticalPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(spinnerSize), strokeWidth = 2.dp)
                Spacer(Modifier.width(if (compact) 6.dp else 8.dp))
                Text(
                    displayStatus,
                    style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (onStop != null) {
                    FilledTonalButton(
                        onClick = onStop,
                        modifier = Modifier.height(buttonHeight),
                        contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 14.dp, vertical = 0.dp),
                    ) {
                        Text(
                            tr("停止", "Stop"),
                            style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}
