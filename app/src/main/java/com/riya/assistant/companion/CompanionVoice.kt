package com.riya.assistant.companion

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.riya.assistant.ui.theme.GlassSurfaceElevated
import com.riya.assistant.ui.theme.NeonCyan
import com.riya.assistant.ui.theme.NeonViolet
import com.riya.assistant.ui.theme.TextPrimary
import com.riya.assistant.ui.theme.TextSecondary
import com.riya.assistant.ui.theme.WarmCoral

/** Where the live voice conversation is right now. */
enum class VoiceState { LISTENING, THINKING, SPEAKING, PAUSED }

/** Added to what the user said while in voice mode, so the character answers the way people talk on a call. */
const val COMPANION_VOICE_HINT =
    "This is a live voice call, not a text chat. Answer as spoken words: one single message of 1 to 3 short, natural sentences, " +
        "do not use |||, no emojis, no lists. The user's words came from speech recognition and may contain small mistakes, so understand what they meant."

/**
 * One round of listening, using the phone's speech recogniser directly (no pop-up dialog), so the conversation can
 * flow hands-free. A fresh recogniser is made for every turn because that is the most reliable way on all phones.
 * All callbacks arrive on the main thread.
 */
class CompanionRecognizer(
    private val ctx: Context,
    private val languageTag: String,
    private val otherTags: List<String>,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    /** Nothing useful was heard (silence, no match, busy, brief network problem). */
    private val onSilence: () -> Unit,
    /** Cannot work at all (no permission, no speech service on the phone). */
    private val onFatal: (String) -> Unit
) {
    private var rec: SpeechRecognizer? = null
    @Volatile private var active = false

    fun start() {
        stop()
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            onFatal("Voice recognition is not available on this phone. You can type instead.")
            return
        }
        val r = try { SpeechRecognizer.createSpeechRecognizer(ctx) } catch (e: Exception) { null }
        if (r == null) {
            onFatal("Voice recognition could not start. You can type instead.")
            return
        }
        rec = r
        active = true
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                if (!active) return
                val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (t.isNotBlank()) onPartial(t)
            }

            override fun onResults(results: Bundle?) {
                if (!active) return
                active = false
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                if (t.isBlank()) onSilence() else onFinal(t)
            }

            override fun onError(error: Int) {
                if (!active) return
                active = false
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    onFatal("Allow the microphone for this app so we can talk.")
                } else {
                    onSilence()
                }
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            if (otherTags.isNotEmpty()) putStringArrayListExtra("android.speech.extra.ADDITIONAL_LANGUAGES", ArrayList(otherTags))
        }
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            active = false
            onSilence()
        }
    }

    fun stop() {
        active = false
        val r = rec ?: return
        rec = null
        try { r.cancel() } catch (e: Exception) {}
        try { r.destroy() } catch (e: Exception) {}
    }
}

/** The "on a call" screen: a big living orb, what is being heard, and the last thing the character said. */
@Composable
fun CompanionVoicePanel(
    profile: CompanionProfile,
    state: VoiceState,
    heard: String,
    lastReply: String,
    notice: String?,
    onOrbTap: () -> Unit,
    onToggleMute: () -> Unit,
    onKeyboard: () -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val color = when (state) {
        VoiceState.LISTENING -> NeonCyan
        VoiceState.THINKING -> NeonViolet
        VoiceState.SPEAKING -> WarmCoral
        VoiceState.PAUSED -> TextSecondary
    }
    val amp = when (state) {
        VoiceState.LISTENING -> 0.07f
        VoiceState.THINKING -> 0.035f
        VoiceState.SPEAKING -> 0.14f
        VoiceState.PAUSED -> 0f
    }
    val ms = when (state) {
        VoiceState.SPEAKING -> 520
        VoiceState.LISTENING -> 900
        else -> 1400
    }
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(ms), RepeatMode.Reverse),
        label = "pulse"
    )
    val scale = 1f + amp * pulse
    val status = when (state) {
        VoiceState.LISTENING -> "Listening\u2026"
        VoiceState.THINKING -> profile.characterName + " is thinking\u2026"
        VoiceState.SPEAKING -> profile.characterName + " is speaking\u2026"
        VoiceState.PAUSED -> "Tap the circle to talk"
    }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(18.dp))
        Text(profile.characterName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Text(status, color = color, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(22.dp))

        Box(
            modifier = Modifier
                .size(210.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(color.copy(alpha = 0.85f), color.copy(alpha = 0.22f), Color.Transparent)))
                .clickable { onOrbTap() },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier.size(120.dp).clip(CircleShape).background(GlassSurfaceElevated),
                contentAlignment = Alignment.Center
            ) { Text(profile.type.emoji, fontSize = 54.sp) }
        }

        Spacer(Modifier.height(22.dp))
        if (heard.isNotBlank() && state == VoiceState.LISTENING) {
            Text(
                "\u201C" + heard + "\u201D", color = TextPrimary, fontSize = 16.sp, textAlign = TextAlign.Center,
                maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            )
        } else if (lastReply.isNotBlank()) {
            Text(
                lastReply, color = TextSecondary, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
                maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            )
        }
        if (notice != null) {
            Text(
                notice, color = WarmCoral, fontSize = 12.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 12.dp, end = 12.dp)
            )
        }

        Box(Modifier.weight(1f))
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onKeyboard, modifier = Modifier.size(56.dp).clip(CircleShape).background(GlassSurfaceElevated)) {
                Icon(Icons.Default.Keyboard, contentDescription = "Switch to typing", tint = TextPrimary)
            }
            IconButton(onClick = onEnd, modifier = Modifier.size(68.dp).clip(CircleShape).background(Color(0xFFE53935))) {
                Icon(Icons.Default.CallEnd, contentDescription = "End voice chat", tint = Color.White)
            }
            IconButton(onClick = onToggleMute, modifier = Modifier.size(56.dp).clip(CircleShape).background(GlassSurfaceElevated)) {
                Icon(
                    if (state == VoiceState.PAUSED) Icons.Default.MicOff else Icons.Default.Mic,
                    contentDescription = if (state == VoiceState.PAUSED) "Start listening" else "Pause listening",
                    tint = if (state == VoiceState.PAUSED) WarmCoral else NeonCyan
                )
            }
        }
    }
}
