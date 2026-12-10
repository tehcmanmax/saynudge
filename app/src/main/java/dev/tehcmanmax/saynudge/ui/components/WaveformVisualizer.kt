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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults
import kotlin.math.PI
import kotlin.math.sin

/**
 * Battery-conscious dynamic acoustic visualizer:
 * - While recording: drives a zero-allocation animated voice-wave ribbon + rolling perceptual
 *   dBFS equalizer bars at display refresh rate.
 * - While idle (or while the mic only hears room noise): stops all infinite animation loops
 *   (0% idle GPU/CPU drain) and renders a perfectly straight line. The wave only moves once the
 *   input rises above [VOICE_WAVE_NOISE_GATE], and its height follows the loudness.
 */
@Composable
fun LiveWaveformCanvas(
    amplitudes: List<Float>,
    currentLevel: Float,
    isRecording: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = SaynudgeThemeDefaults.palette

    // Only run the infinite phase animation while actively recording so idle GPU usage is 0%.
    val phase = if (isRecording) {
        val phaseTransition = rememberInfiniteTransition(label = "voiceWavePhase")
        val animatedPhase by phaseTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "wavePhase"
        )
        animatedPhase
    } else {
        0f
    }

    val animatedLevel by animateFloatAsState(
        targetValue = if (isRecording) currentLevel.coerceIn(0f, 1.0f) else 0f,
        animationSpec = tween(durationMillis = 75),
        label = "liveVoiceLevel"
    )

    val primaryPath = remember { Path() }
    val harmonicPath = remember { Path() }
    val barBrush = remember(palette, isRecording) {
        Brush.horizontalGradient(
            colors = listOf(
                palette.secondary.copy(alpha = if (isRecording) 0.55f else 0.25f),
                palette.accent.copy(alpha = if (isRecording) 0.65f else 0.30f),
                palette.accentGlow.copy(alpha = if (isRecording) 0.65f else 0.30f),
                palette.secondary.copy(alpha = if (isRecording) 0.55f else 0.25f)
            )
        )
    }
    val ribbonBrush = remember(palette) {
        Brush.horizontalGradient(
            colors = listOf(
                palette.secondary,
                palette.accent,
                palette.accentGlow,
                palette.secondary
            )
        )
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(152.dp)
    ) {
        val count = amplitudes.size.coerceAtLeast(2)
        val centerY = size.height / 2f
        val maxHalfHeight = size.height * 0.44f

        // 1. Background acoustic equalizer bars
        val totalSpacing = size.width * 0.42f
        val barWidth = ((size.width - totalSpacing) / count).coerceAtLeast(2.5.dp.toPx())
        val gap = (size.width - barWidth * count) / (count - 1)
        val cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val minVisibleHalfHeight = 0.75.dp.toPx()

        // Bars only appear for sound above the noise gate; silence leaves just the straight line.
        if (isRecording) amplitudes.forEachIndexed { idx, rawAmp ->
            val progress = idx.toFloat() / (count - 1)
            val edgeEnvelope = sin(progress * PI).toFloat().coerceIn(0.18f, 1f)
            val gated = voiceWaveEnergy(rawAmp)
            val halfH = gated * maxHalfHeight * edgeEnvelope * 0.92f
            if (halfH < minVisibleHalfHeight) return@forEachIndexed
            val x = idx * (barWidth + gap)

            drawRoundRect(
                brush = barBrush,
                topLeft = Offset(x, centerY - halfH),
                size = Size(barWidth, halfH * 2f),
                cornerRadius = cornerRadius
            )
        }

        // 2. Smooth continuous voice-wave line (reusing Path allocations per frame)
        val linePoints = 72
        primaryPath.reset()
        harmonicPath.reset()

        for (i in 0..linePoints) {
            val t = i.toFloat() / linePoints
            val x = t * size.width
            val sampleIdx = (t * (count - 1)).toInt().coerceIn(0, count - 1)
            val sampleAmp = amplitudes.getOrElse(sampleIdx) { 0f }
            val window = sin(t * PI).toFloat()

            val energy = if (isRecording) {
                voiceWaveEnergy(sampleAmp * 0.68f + animatedLevel * 0.32f)
            } else {
                0f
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

        drawPath(
            path = harmonicPath,
            color = palette.secondary.copy(alpha = if (isRecording) 0.55f else 0.25f),
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )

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

/**
 * Non-interactive hardware trigger status indicator.
 * Recording is started and stopped exclusively via physical Volume Up + Volume Down buttons.
 * Runs its pulsing halo animation strictly while recording to avoid idle battery drain.
 */
@Composable
fun VolumeTriggerStatusIndicator(
    isRecording: Boolean,
    isProcessing: Boolean,
    modifier: Modifier = Modifier,
    onStartRecording: (() -> Unit)? = null,
    isImporting: Boolean = false,
    isVoiceStopAvailable: Boolean = false,
    isSilenceStopEnabled: Boolean = false
) {
    val palette = SaynudgeThemeDefaults.palette

    val ringColor by animateColorAsState(
        targetValue = when {
            isProcessing -> palette.secondary
            isRecording -> palette.accentGlow
            else -> palette.border
        },
        label = "ringColor"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(palette.surface)
            .border(1.dp, ringColor, RoundedCornerShape(22.dp))
            .padding(horizontal = 18.dp, vertical = 18.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(64.dp)
        ) {
            if (isRecording) {
                val pulseTransition = rememberInfiniteTransition(label = "hardwarePulse")
                val pulseScale by pulseTransition.animateFloat(
                    initialValue = 1.0f,
                    targetValue = 1.18f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 820, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "pulseScale"
                )
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(palette.accent.copy(alpha = 0.22f))
                )
            }
            val showStartButton = onStartRecording != null && !isRecording && !isProcessing
            val circleModifier = if (showStartButton) {
                Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(palette.accent)
                    .border(1.5.dp, palette.accentGlow, CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = START_RECORDING_LABEL,
                        onClick = { onStartRecording?.invoke() }
                    )
            } else {
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (isRecording) palette.accent else palette.surfaceVariant)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = circleModifier
            ) {
                when {
                    isProcessing -> {
                        CircularProgressIndicator(
                            color = palette.secondary,
                            strokeWidth = 2.6.dp,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    isRecording -> {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = "Recording active",
                            tint = palette.onAccent,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    showStartButton -> {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = START_RECORDING_LABEL,
                            tint = palette.onAccent,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    else -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp)
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeDown,
                                contentDescription = null,
                                tint = palette.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        val copy = volumeTriggerStatusCopy(
            isRecording = isRecording,
            isProcessing = isProcessing,
            hasStartButton = onStartRecording != null,
            isImporting = isImporting,
            isVoiceStopAvailable = isVoiceStopAvailable,
            isSilenceStopEnabled = isSilenceStopEnabled
        )
        Text(
            text = copy.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (isRecording) palette.accent else palette.textPrimary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = copy.subtitle,
            style = MaterialTheme.typography.labelMedium,
            color = palette.textSecondary,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Normalized input level (0..1, where ~0.04 is a silent mic) below which the wave stays flat.
 * 0.15 ≈ -48 dBFS: above typical quiet-room noise, well below normal speech.
 */
internal const val VOICE_WAVE_NOISE_GATE = 0.15f

/**
 * Maps a normalized mic level to wave energy: 0 at or below the noise gate (straight line),
 * rising linearly to 1 at full loudness. Pure so it can be unit-tested.
 */
internal fun voiceWaveEnergy(level: Float): Float {
    if (level.isNaN() || level <= VOICE_WAVE_NOISE_GATE) return 0f
    return ((level - VOICE_WAVE_NOISE_GATE) / (1f - VOICE_WAVE_NOISE_GATE)).coerceIn(0f, 1f)
}

internal const val START_RECORDING_LABEL = "Start recording"

/** Shown while recording whenever the built-in "nudge" keyword model is usable (always on). */
internal const val VOICE_STOP_RECORDING_TITLE = "Say “nudge” to finish recording"

/** Shown while recording when the opt-in silence auto-stop is on but the keyword model is not. */
internal const val SILENCE_STOP_RECORDING_TITLE = "Listening • Pause to finish"

internal const val SILENCE_STOP_WITH_VOICE_SUBTITLE = "Or just pause, tap × or press Vol+ & Vol−."

internal data class TriggerStatusCopy(val title: String, val subtitle: String)

/** Status copy under the capture indicator. Pure so it can be unit-tested. */
internal fun volumeTriggerStatusCopy(
    isRecording: Boolean,
    isProcessing: Boolean,
    hasStartButton: Boolean,
    isImporting: Boolean = false,
    isVoiceStopAvailable: Boolean = false,
    isSilenceStopEnabled: Boolean = false
): TriggerStatusCopy = when {
    isProcessing && isImporting -> TriggerStatusCopy(
        "Importing & transcribing…",
        "Converting the audio file and extracting any spoken date."
    )
    isProcessing -> TriggerStatusCopy(
        "Transcribing & scheduling…",
        "Saving voice audio and extracting any spoken date."
    )
    isRecording && isVoiceStopAvailable -> TriggerStatusCopy(
        VOICE_STOP_RECORDING_TITLE,
        if (isSilenceStopEnabled) SILENCE_STOP_WITH_VOICE_SUBTITLE else "Or tap × / press Vol+ & Vol−."
    )
    isRecording && isSilenceStopEnabled -> TriggerStatusCopy(
        SILENCE_STOP_RECORDING_TITLE,
        "Or tap × / press Vol+ & Vol−."
    )
    isRecording -> TriggerStatusCopy(
        "Listening • Tap × or press Vol+ & Vol− to finish",
        "Speak clearly, then tap the center × or press Vol+ & Vol−."
    )
    hasStartButton -> TriggerStatusCopy(
        "Tap the mic or press Vol+ & Vol− together",
        "Works from your lock screen"
    )
    else -> TriggerStatusCopy(
        "Press Vol+ & Vol− together to record",
        "Works from your lock screen"
    )
}

/**
 * Centered cross (×) button shown strictly while recording is active so the user can finish
 * and save the current voice reminder with a single tap (in addition to Volume Up + Down).
 * Never displayed while idle—idle starts via the mic button or Vol+ & Vol−.
 */
@Composable
fun FinishRecordingCrossButton(
    onFinishRecording: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = SaynudgeThemeDefaults.palette
    val pulseTransition = rememberInfiniteTransition(label = "finishCrossPulse")
    val haloScale by pulseTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.14f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "finishCrossHaloScale"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(88.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .scale(haloScale)
                    .clip(CircleShape)
                    .background(palette.accent.copy(alpha = 0.22f))
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(palette.accent)
                    .border(1.5.dp, palette.accentGlow, CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "Finish recording",
                        onClick = onFinishRecording
                    )
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Finish recording",
                    tint = palette.onAccent,
                    modifier = Modifier.size(32.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Finish recording",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = palette.textSecondary
        )
    }
}
