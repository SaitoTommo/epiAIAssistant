package com.phoneai.convo.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Disabled ASR control retained for a possible future restoration. */
@Composable
fun VoiceInputButton(
    listening: Boolean,
    level: Float,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clampedLevel = level.coerceIn(0f, 1f)
    val pulse by rememberInfiniteTransition(label = "voice-pulse").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "voice-pulse-value",
    )
    val visualLevel by animateFloatAsState(
        targetValue = if (listening) (0.18f + clampedLevel * 0.82f).coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = 90),
        label = "voice-level",
    )

    val voiceDescription = if (listening) tr("停止语音输入", "Stop voice input") else tr("开始语音输入", "Start voice input")
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimaryContainer
    val surface = MaterialTheme.colorScheme.surfaceVariant
    val ringAlpha = if (listening) 0.22f + visualLevel * 0.32f + pulse * 0.12f else 0f
    val scale = 1f + visualLevel * 0.18f + if (listening) pulse * 0.04f else 0f

    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.semantics {
            contentDescription = voiceDescription
        },
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = if (listening) primary.copy(alpha = 0.16f) else surface,
            contentColor = onPrimary,
        ),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(36.dp)) {
            Canvas(Modifier.size((30.dp * scale).coerceAtMost(38.dp))) {
                if (listening) {
                    drawCircle(
                        color = primary.copy(alpha = ringAlpha),
                        radius = size.minDimension / 2f,
                    )
                    drawCircle(
                        color = primary.copy(alpha = 0.25f + visualLevel * 0.35f),
                        radius = size.minDimension * (0.28f + visualLevel * 0.14f),
                        style = Stroke(width = 2.4.dp.toPx()),
                    )
                }

                val stroke = 2.2.dp.toPx()
                val iconColor = if (listening) primary else onPrimary.copy(alpha = 0.78f)
                val micWidth = size.width * 0.28f
                val micHeight = size.height * 0.42f
                val micLeft = center.x - micWidth / 2f
                val micTop = center.y - micHeight * 0.72f
                drawRoundRect(
                    color = iconColor,
                    topLeft = Offset(micLeft, micTop),
                    size = Size(micWidth, micHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(micWidth / 2f, micWidth / 2f),
                    style = Stroke(width = stroke),
                )
                drawArc(
                    color = iconColor,
                    startAngle = 35f,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(center.x - micWidth * 0.9f, center.y - micHeight * 0.42f),
                    size = Size(micWidth * 1.8f, micHeight * 1.15f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                drawLine(
                    color = iconColor,
                    start = Offset(center.x, center.y + micHeight * 0.42f),
                    end = Offset(center.x, center.y + micHeight * 0.72f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = iconColor,
                    start = Offset(center.x - micWidth * 0.44f, center.y + micHeight * 0.72f),
                    end = Offset(center.x + micWidth * 0.44f, center.y + micHeight * 0.72f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
