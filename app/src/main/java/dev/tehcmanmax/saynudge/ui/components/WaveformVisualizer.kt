package dev.tehcmanmax.saynudge.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Dynamic acoustic visualizer combining:
 * 1. Responsive equalizer bars driven by rolling perceptual dBFS microphone amplitudes.
 * 2. A glowing, continuous voice-wave ribbon line that ripples and peaks smoothly whenever
 *    the user speaks (and breathes gently while idle).
 */
@Composable
fun LiveWaveformCanvas(
    amplitudes: List<Float>,
    currentLevel: Float,
    isRecording: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = SaynudgeThemeDefaults.palette
    val phaseTransition = rememberInfiniteTransition(label = "voiceWavePhase")
    val phase by phaseTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )
    val animatedLevel by animateFloatAsState(
        targetValue = if (isRecording) currentLevel.coerceIn(0.06f, 1.0f) else 0.05f,
        animationSpec = tween(durationMillis = 75),
        label = "liveVoiceLevel"
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(142.dp)
    ) {
        val count = amplitudes.size.coerceAtLeast(2)
        val centerY = size.height / 2f
        val maxHalfHeight = size.height * 0.44f

        val barBrush = Brush.horizontalGradient(
            colors = listOf(
                palette.secondary.copy(alpha = if (isRecording) 0.55f else 0.25f),
                palette.accent.copy(alpha = if (isRecording) 0.65f else 0.30f),
                palette.accentGlow.copy(alpha = if (isRecording) 0.65f else 0.30f),
                palette.secondary.copy(alpha = if (isRecording) 0.55f else 0.25f)
            )
        )

        // 1. Background acoustic equalizer bars
        val totalSpacing = size.width * 0.42f
        val barWidth = ((size.width - totalSpacing) / count).coerceAtLeast(2.5.dp.toPx())
        val gap = (size.width - barWidth * count) / (count - 1)

        amplitudes.forEachIndexed { idx, rawAmp ->
            val progress = idx.toFloat() / (count - 1)
            val edgeEnvelope = sin(progress * PI).toFloat().coerceIn(0.18f, 1f)
            val clamped = rawAmp.coerceIn(0.04f, 1.0f)
            val halfH = (clamped * maxHalfHeight * edgeEnvelope * 0.92f).coerceAtLeast(3.dp.toPx())
            val x = idx * (barWidth + gap)

            drawRoundRect(
                brush = barBrush,
                topLeft = Offset(x, centerY - halfH),
                size = Size(barWidth, halfH * 2f),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }

        // 2. Smooth continuous voice-wave line (primary + softer harmonic echo line)
        val linePoints = 72
        val primaryPath = Path()
        val harmonicPath = Path()

        for (i in 0..linePoints) {
            val t = i.toFloat() / linePoints
            val x = t * size.width
            val sampleIdx = (t * (count - 1)).toInt().coerceIn(0, count - 1)
            val sampleAmp = amplitudes[sampleIdx].coerceIn(0.04f, 1.0f)
            val window = sin(t * PI).toFloat()

            // Active voice amplitude drives unmistakable real-time oscillation along the line
            val energy = if (isRecording) {
                (sampleAmp * 0.68f + animatedLevel * 0.32f).coerceIn(0.08f, 1.0f)
            } else {
                0.06f
            }

            val wavePrimary = sin(t * 15f - phase * 2.4f) * 0.72f +
                sin(t * 27f + phase * 1.6f) * 0.28f
            val waveSecondary = sin(t * 11f + phase * 1.9f) * 0.65f +
                sin(t * 21f - phase * 1.3f) * 0.35f

            val yPrimary = centerY + wavePrimary * maxHalfHeight * energy * window
            val ySecondary = centerY + waveSecondary * maxHalfHeight * energy * window * 0.68f

            if (i == 0) {
                primaryPath.moveTo(x, yPrimary)
                harmonicPath.moveTo(x, ySecondary)
            } else {
                primaryPath.lineTo(x, yPrimary)
                harmonicPath.lineTo(x, ySecondary)
            }
        }

        val ribbonBrush = Brush.horizontalGradient(
            colors = listOf(
                palette.secondary,
                palette.accent,
                palette.accentGlow,
                palette.secondary
            )
        )

        // Subtle soft aura behind the voice line when recording
        if (isRecording) {
            drawPath(
                path = primaryPath,
                brush = ribbonBrush,
                alpha = 0.26f,
                style = Stroke(
                    width = 10.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }

        // Secondary harmonic line
        drawPath(
            path = harmonicPath,
            color = palette.secondary.copy(alpha = if (isRecording) 0.55f else 0.25f),
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )

        // Crisp foreground moving voice line
        drawPath(
            path = primaryPath,
            brush = ribbonBrush,
            alpha = if (isRecording) 1.0f else 0.55f,
            style = Stroke(
                width = (if (isRecording) 3.4f else 2.2f).dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

@Composable
fun HoldToRecordButton(
    isRecording: Boolean,
    isProcessing: Boolean,
    handsFreeActive: Boolean,
    onPressStart: () -> Unit,
    onPressRelease: () -> Unit,
    onTapStopHandsFree: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = SaynudgeThemeDefaults.palette
    val haptics = LocalHapticFeedback.current
    val currentIsRecording by rememberUpdatedState(isRecording)
    val currentIsProcessing by rememberUpdatedState(isProcessing)
    val currentHandsFree by rememberUpdatedState(handsFreeActive)
    val currentOnPressStart by rememberUpdatedState(onPressStart)
    val currentOnPressRelease by rememberUpdatedState(onPressRelease)
    val currentOnTapStopHandsFree by rememberUpdatedState(onTapStopHandsFree)

    val pulseTransition = rememberInfiniteTransition(label = "recordPulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 820, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )
    val buttonScale by animateFloatAsState(
        targetValue = if (isRecording) 1.08f else 1.0f,
        label = "btnScale"
    )

    val outerColor by animateColorAsState(
        targetValue = when {
            isProcessing -> palette.secondary.copy(alpha = 0.24f)
            isRecording -> palette.accent.copy(alpha = 0.28f)
            else -> palette.surfaceVariant
        },
        label = "outerColor"
    )
    val coreColor by animateColorAsState(
        targetValue = when {
            isProcessing -> palette.surfaceVariant
            isRecording -> palette.accent
            else -> palette.surface
        },
        label = "coreColor"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(164.dp)
        ) {
            if (isRecording) {
                Box(
                    modifier = Modifier
                        .size(140.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(palette.accent.copy(alpha = 0.18f))
                )
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(126.dp)
                    .scale(buttonScale)
                    .clip(CircleShape)
                    .background(outerColor)
                    .border(
                        width = 2.dp,
                        color = if (isRecording) palette.accentGlow else palette.border,
                        shape = CircleShape
                    )
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                if (currentIsProcessing) return@detectTapGestures
                                if (currentHandsFree && currentIsRecording) {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    currentOnTapStopHandsFree()
                                    return@detectTapGestures
                                }
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                currentOnPressStart()
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    currentOnPressRelease()
                                }
                            }
                        )
                    }
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(coreColor)
                ) {
                    when {
                        isProcessing -> {
                            CircularProgressIndicator(
                                color = palette.secondary,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        isRecording && handsFreeActive -> {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop recording",
                                tint = palette.onAccent,
                                modifier = Modifier.size(44.dp)
                            )
                        }
                        isRecording -> {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = "Recording active",
                                tint = palette.onAccent,
                                modifier = Modifier.size(44.dp)
                            )
                        }
                        else -> {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = "Hold to record voice reminder",
                                tint = palette.accent,
                                modifier = Modifier.size(44.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = when {
                isProcessing -> "Transcribing & scheduling..."
                isRecording && handsFreeActive -> "Recording • Tap to finish"
                isRecording -> "Listening • Release to save"
                else -> "Hold to speak a reminder"
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (isRecording) palette.accent else palette.textPrimary
        )
    }
}
