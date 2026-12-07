package dev.tehcmanmax.saynudge.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeColors
import kotlin.math.abs

@Composable
fun LiveWaveformCanvas(
    amplitudes: List<Float>,
    isRecording: Boolean,
    modifier: Modifier = Modifier
) {
    val activeBarColor by animateColorAsState(
        targetValue = if (isRecording) SaynudgeColors.Amber else SaynudgeColors.Sky.copy(alpha = 0.55f),
        label = "waveColor"
    )
    val secondaryColor by animateColorAsState(
        targetValue = if (isRecording) SaynudgeColors.Sky else SaynudgeColors.Border,
        label = "waveColorSecondary"
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(132.dp)
    ) {
        val count = amplitudes.size.coerceAtLeast(1)
        val totalSpacing = size.width * 0.38f
        val barWidth = ((size.width - totalSpacing) / count).coerceAtLeast(3.dp.toPx())
        val gap = if (count > 1) (size.width - barWidth * count) / (count - 1) else 0f
        val centerY = size.height / 2f
        val maxHalfHeight = size.height * 0.45f

        val brush = Brush.horizontalGradient(
            colors = listOf(secondaryColor, activeBarColor, SaynudgeColors.Amber, secondaryColor)
        )

        amplitudes.forEachIndexed { idx, rawAmp ->
            val clamped = rawAmp.coerceIn(0.05f, 1.0f)
            // Subtle center taper makes idle and active waves feel organic and acoustic
            val centerRatio = 1f - abs((idx.toFloat() / (count - 1).coerceAtLeast(1)) - 0.5f) * 0.45f
            val halfH = (clamped * maxHalfHeight * centerRatio).coerceAtLeast(4.dp.toPx())
            val x = idx * (barWidth + gap)

            drawRoundRect(
                brush = brush,
                topLeft = Offset(x, centerY - halfH),
                size = Size(barWidth, halfH * 2f),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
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
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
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
            isProcessing -> SaynudgeColors.Sky.copy(alpha = 0.25f)
            isRecording -> SaynudgeColors.Amber.copy(alpha = 0.28f)
            else -> SaynudgeColors.SurfaceVariant
        },
        label = "outerColor"
    )
    val coreColor by animateColorAsState(
        targetValue = when {
            isProcessing -> SaynudgeColors.SurfaceVariant
            isRecording -> SaynudgeColors.Amber
            else -> SaynudgeColors.Surface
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
                        .background(SaynudgeColors.Amber.copy(alpha = 0.16f))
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
                        color = if (isRecording) SaynudgeColors.Amber else SaynudgeColors.Border,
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
                                color = SaynudgeColors.Sky,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        isRecording && handsFreeActive -> {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop recording",
                                tint = Color(0xFF161005),
                                modifier = Modifier.size(44.dp)
                            )
                        }
                        isRecording -> {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = "Recording active",
                                tint = Color(0xFF161005),
                                modifier = Modifier.size(44.dp)
                            )
                        }
                        else -> {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = "Hold to record voice reminder",
                                tint = SaynudgeColors.Amber,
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
            color = if (isRecording) SaynudgeColors.Amber else SaynudgeColors.TextPrimary
        )
    }
}
