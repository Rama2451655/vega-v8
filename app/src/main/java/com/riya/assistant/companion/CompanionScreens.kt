package com.riya.assistant.companion

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.riya.assistant.service.WakeBridge
import kotlinx.coroutines.delay
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.riya.assistant.ui.theme.GlassSurface
import com.riya.assistant.ui.theme.GlassSurfaceElevated
import com.riya.assistant.ui.theme.NeonCyan
import com.riya.assistant.ui.theme.NeonPurple
import com.riya.assistant.ui.theme.NeonViolet
import com.riya.assistant.ui.theme.TextPrimary
import com.riya.assistant.ui.theme.TextSecondary
import com.riya.assistant.ui.theme.WarmCoral
import java.util.Locale

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

// ---------------------------------------------------------------------------------------------
// Dashboard toggle
// ---------------------------------------------------------------------------------------------

/**
 * The companion switch shown on the home screen (the function keeps its old name so nothing else has to change).
 * Turning it on the first time opens the registration popup; after that it opens the chat straight away.
 */
@Composable
fun LonelinessToggleCard(vm: CompanionViewModel, onOpenChat: () -> Unit) {
    var showRegister by remember { mutableStateOf(false) }
    val p = vm.profile
    val on = vm.enabled && p != null
    val shape = RoundedCornerShape(18.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(GlassSurfaceElevated.copy(alpha = 0.85f))
            .border(BorderStroke(1.dp, WarmCoral.copy(alpha = if (on) 0.75f else 0.28f)), shape)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Favorite,
                contentDescription = null,
                tint = WarmCoral,
                modifier = Modifier.size(26.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Your companion",
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp
                )
                Text(
                    if (on && p != null) "${p.characterName} is online. Say hi \uD83D\uDC4B"
                    else "Chat or talk with an Amma, Nanna, sibling, friend or partner who knows you and always has time.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = on,
                onCheckedChange = { wantOn ->
                    if (wantOn) {
                        if (vm.profile == null) {
                            showRegister = true
                        } else {
                            vm.setCompanionEnabled(true)
                            onOpenChat()
                        }
                    } else {
                        vm.setCompanionEnabled(false)
                    }
                }
            )
        }
        if (on && p != null) {
            Spacer(Modifier.height(10.dp))
            Button(onClick = onOpenChat, modifier = Modifier.fillMaxWidth()) {
                Text("Talk to ${p.characterName} ${p.type.emoji}")
            }
        }
    }

    if (showRegister) {
        CompanionRegistrationDialog(
            initial = null,
            onDismiss = { showRegister = false },
            onSave = { profile ->
                vm.saveProfile(profile)
                showRegister = false
                onOpenChat()
            }
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Registration popup
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CompanionRegistrationDialog(
    initial: CompanionProfile?,
    onDismiss: () -> Unit,
    onSave: (CompanionProfile) -> Unit
) {
    var userName by remember { mutableStateOf(initial?.userName ?: "") }
    var charName by remember { mutableStateOf(initial?.characterName ?: "") }
    var type by remember { mutableStateOf(initial?.type ?: CompanionType.AMMA) }
    var ageText by remember { mutableStateOf(initial?.age?.toString() ?: "") }
    var langs by remember { mutableStateOf(initial?.languages ?: emptyList<String>()) }
    var profession by remember { mutableStateOf(initial?.profession ?: "") }
    var romantic by remember { mutableStateOf(initial?.romanticMode ?: false) }
    var error by remember { mutableStateOf<String?>(null) }

    val age: Int? = ageText.toIntOrNull()
    val isMinor = age != null && age < CompanionPolicy.ADULT_AGE
    val isAdult = age != null && age >= CompanionPolicy.ADULT_AGE

    // A minor can never keep a girlfriend / boyfriend character or flirty mode.
    LaunchedEffect(age) {
        if (age != null && !CompanionPolicy.typeAllowed(type, age)) {
            type = CompanionType.BEST_FRIEND
        }
        if (age == null || !CompanionPolicy.romanticAllowed(type, age)) {
            romantic = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = GlassSurface,
            contentColor = TextPrimary,
            modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.92f)
        ) {
            Column(Modifier.fillMaxSize().padding(18.dp)) {
                Text(
                    if (initial == null) "Meet your companion \uD83D\uDC97" else "Edit your companion",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp
                )
                Text(
                    "Tell me a little about you. This stays only on your phone.",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 10.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = userName,
                        onValueChange = { userName = it.take(40) },
                        label = { Text("Your name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = ageText,
                        onValueChange = { ageText = it.filter { ch -> ch.isDigit() }.take(3) },
                        label = { Text("Your age") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Who do you want to talk to?", color = NeonPurple, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CompanionType.values().forEach { t ->
                            val allowed = age == null || CompanionPolicy.typeAllowed(t, age)
                            FilterChip(
                                selected = type == t,
                                onClick = { type = t },
                                enabled = allowed,
                                label = { Text(t.emoji + " " + t.label) }
                            )
                        }
                    }
                    if (isMinor) {
                        Text(
                            "You are under 18, so family and friend characters are available. Girlfriend and boyfriend characters are for adults only.",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                    OutlinedTextField(
                        value = charName,
                        onValueChange = { charName = it.take(40) },
                        label = { Text("Character name (what should I be called?)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isAdult && type.romantic) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { romantic = !romantic },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = romantic, onCheckedChange = { romantic = it })
                            Text(
                                "Flirty and romantic talk (always respectful, never explicit)",
                                color = TextPrimary,
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Text("Languages you want to talk in", color = NeonPurple, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(
                        if (langs.isEmpty()) "Tap one or more. Your first pick is the main language, and I will reply in whichever one you speak."
                        else "Main language: ${langs.first()}. I will reply in whichever of these you speak.",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        COMPANION_LANGUAGES.forEach { l ->
                            val selected = l.name in langs
                            FilterChip(
                                selected = selected,
                                onClick = { langs = if (selected) langs - l.name else langs + l.name },
                                label = { Text(if (l.nativeName == l.name) l.name else l.name + " \u00B7 " + l.nativeName) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = profession,
                        onValueChange = { profession = it.take(60) },
                        label = { Text("Your profession (student, engineer, ...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Privacy: what you share stays encrypted on this phone. It is not uploaded for storage and no one else can read it. " +
                            "Your latest messages are sent to Gemini only to write each reply.",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                val err = error
                if (err != null) {
                    Text(err, color = WarmCoral, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel", color = TextSecondary) }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        val a = ageText.toIntOrNull() ?: -1
                        when {
                            userName.isBlank() -> error = "Please tell me your name."
                            a < 0 -> error = "Please enter your age."
                            a < CompanionPolicy.MIN_AGE -> error = "Sorry, this feature is for people aged 13 and older."
                            a > CompanionPolicy.MAX_AGE -> error = "Please enter a valid age."
                            charName.isBlank() -> error = "Please give your character a name."
                            langs.isEmpty() -> error = "Please pick at least one language."
                            else -> {
                                error = null
                                onSave(
                                    CompanionPolicy.sanitize(
                                        CompanionProfile(
                                            userName = userName,
                                            characterName = charName,
                                            type = type,
                                            age = a,
                                            languages = langs,
                                            profession = profession,
                                            romanticMode = romantic
                                        )
                                    )
                                )
                            }
                        }
                    }) {
                        Text(if (initial == null) "Start talking" else "Save")
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Chat screen
// ---------------------------------------------------------------------------------------------

private val MOOD_CHIPS: List<Pair<String, String>> = listOf(
    "\uD83D\uDE0A Happy" to "I'm feeling happy today",
    "\uD83D\uDE14 Sad" to "I'm feeling sad",
    "\uD83D\uDE1F Stressed" to "I'm stressed and worried",
    "\uD83D\uDE34 Tired" to "I'm so tired",
    "\uD83E\uDD70 Missing you" to "I'm missing you",
    "\uD83D\uDCAC Need advice" to "I need your advice"
)

@Composable
private fun ChatBubble(msg: CompanionMessage) {
    val mine = msg.fromUser
    val shape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (mine) 18.dp else 4.dp,
        bottomEnd = if (mine) 4.dp else 18.dp
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(shape)
                .background(if (mine) NeonViolet.copy(alpha = 0.55f) else GlassSurfaceElevated)
                .then(if (mine) Modifier else Modifier.border(BorderStroke(1.dp, WarmCoral.copy(alpha = 0.25f)), shape))
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(msg.text, color = TextPrimary, fontSize = 15.sp, lineHeight = 21.sp)
        }
    }
}

@Composable
fun CompanionChatScreen(vm: CompanionViewModel, onBack: () -> Unit) {
    val profile = vm.profile
    if (profile == null) {
        LaunchedEffect(Unit) { onBack() }
        Box(Modifier.fillMaxSize())
        return
    }

    val context = LocalContext.current
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var showClear by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var ttsReady by remember { mutableStateOf(false) }
    val openedAt = remember { System.currentTimeMillis() }
    val primaryLang = profile.languages.firstOrNull() ?: "English"

    // ---- voice mode state ----
    var voiceMode by remember { mutableStateOf(false) }
    var voiceState by remember { mutableStateOf(VoiceState.PAUSED) }
    var heard by remember { mutableStateOf("") }
    var voiceNote by remember { mutableStateOf<String?>(null) }
    var foreground by remember { mutableStateOf(true) }
    val recogHolder = remember { arrayOfNulls<CompanionRecognizer>(1) }
    val troubles = remember { intArrayOf(0) }
    val seqAtSend = remember { intArrayOf(0) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    // Private by design: no screenshots / screen recording of this chat, and it never shows over the lock screen.
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            activity.setShowWhenLocked(false)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                activity.setShowWhenLocked(true)
            }
        }
    }

    val tts = remember {
        TextToSpeech(context.applicationContext) { status -> ttsReady = status == TextToSpeech.SUCCESS }
    }
    DisposableEffect(Unit) {
        onDispose {
            tts.stop()
            tts.shutdown()
        }
    }

    fun speak(text: String): Boolean {
        if (!ttsReady) return false
        val plain = CompanionLang.speakable(text)
        if (plain.isBlank()) return false
        val tag = CompanionLang.detectTag(plain, profile.languages)
        val res = tts.setLanguage(Locale.forLanguageTag(tag))
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) return false
        val high = profile.type == CompanionType.AMMA || profile.type == CompanionType.SISTER || profile.type == CompanionType.GIRLFRIEND
        tts.setPitch(if (high) 1.12f else 0.9f)
        tts.setSpeechRate(0.95f)
        return tts.speak(plain, TextToSpeech.QUEUE_FLUSH, com.riya.assistant.voice.VoiceBoost.prepare(context), "companion_reply") == TextToSpeech.SUCCESS
    }

    // ---- live voice conversation: listen -> think -> speak -> listen ... ----
    fun stopListening() {
        recogHolder[0]?.stop()
        recogHolder[0] = null
    }

    fun listenNow() {
        if (!voiceMode || !foreground) return
        stopListening()
        heard = ""
        voiceState = VoiceState.LISTENING
        val r = CompanionRecognizer(
            ctx = context,
            languageTag = CompanionLang.tagFor(primaryLang),
            otherTags = profile.languages.drop(1).map { CompanionLang.tagFor(it) },
            onPartial = { heard = it },
            onFinal = { text ->
                troubles[0] = 0
                heard = ""
                voiceNote = null
                voiceState = VoiceState.THINKING
                seqAtSend[0] = vm.replySeq
                vm.send(text, COMPANION_VOICE_HINT)
            },
            onSilence = {
                troubles[0]++
                if (troubles[0] >= 5) {
                    voiceState = VoiceState.PAUSED
                    voiceNote = "I stopped listening because it was quiet. Tap the circle when you want to talk."
                } else {
                    mainHandler.postDelayed({ if (voiceMode && voiceState == VoiceState.LISTENING) listenNow() }, 350L)
                }
            },
            onFatal = { msg ->
                voiceState = VoiceState.PAUSED
                voiceNote = msg
            }
        )
        recogHolder[0] = r
        r.start()
    }

    fun enterVoice() {
        tts.stop()
        voiceNote = null
        troubles[0] = 0
        voiceMode = true
        WakeBridge.companionVoiceActive = true
        WakeBridge.pauseWakeListening()
        mainHandler.postDelayed({ if (voiceMode) listenNow() }, 600L)
    }

    fun leaveVoice() {
        voiceMode = false
        stopListening()
        tts.stop()
        WakeBridge.companionVoiceActive = false
        voiceState = VoiceState.PAUSED
        heard = ""
        voiceNote = null
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) enterVoice() else vm.postNotice("Please allow the microphone to talk with " + profile.characterName + ". You can still type.")
    }

    fun requestVoice() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) enterVoice()
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun onOrbTap() {
        when (voiceState) {
            VoiceState.SPEAKING -> { tts.stop(); troubles[0] = 0; listenNow() }   // interrupt and talk
            VoiceState.LISTENING -> { stopListening(); voiceState = VoiceState.PAUSED }
            VoiceState.PAUSED -> { voiceNote = null; troubles[0] = 0; listenNow() }
            VoiceState.THINKING -> {}
        }
    }

    // When the character finishes speaking in voice mode, listen again without a tap.
    DisposableEffect(ttsReady) {
        if (ttsReady) {
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    mainHandler.post { if (voiceMode && voiceState == VoiceState.SPEAKING) listenNow() }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post { if (voiceMode && voiceState == VoiceState.SPEAKING) listenNow() }
                }
            })
        }
        onDispose {}
    }

    // Free the microphone when the screen closes; pause the call while the app is in the background.
    DisposableEffect(Unit) {
        val owner = context.findActivity() as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && voiceMode) {
                foreground = false
                stopListening()
                tts.stop()
                voiceState = VoiceState.PAUSED
                WakeBridge.companionVoiceActive = false
            } else if (event == Lifecycle.Event.ON_RESUME && voiceMode && !foreground) {
                foreground = true
                WakeBridge.companionVoiceActive = true
                WakeBridge.pauseWakeListening()
                mainHandler.postDelayed({ if (voiceMode) listenNow() }, 600L)
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            mainHandler.removeCallbacksAndMessages(null)
            stopListening()
            WakeBridge.companionVoiceActive = false
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) vm.send(spoken)
        }
    }

    fun startListening() {
        val others = ArrayList<String>()
        profile.languages.drop(1).forEach { others.add(CompanionLang.tagFor(it)) }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, CompanionLang.tagFor(primaryLang))
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Talk to " + profile.characterName)
            if (others.isNotEmpty()) putStringArrayListExtra("android.speech.extra.ADDITIONAL_LANGUAGES", others)
        }
        try {
            speechLauncher.launch(intent)
        } catch (e: Exception) {
            vm.postNotice("Voice input is not available on this phone. You can type instead.")
        }
    }

    fun sendTyped() {
        val t = input.trim()
        if (t.isEmpty()) return
        input = ""
        vm.send(t)
    }

    // Welcome the user, once per visit.
    LaunchedEffect(Unit) { vm.greetIfNeeded() }

    // Speak new companion replies out loud (in the language they are written in).
    LaunchedEffect(vm.replySeq, ttsReady) {
        if (vm.replySeq > 0 && vm.lastReply.isNotBlank() && vm.lastReplyAt >= openedAt) {
            if (voiceMode) {
                if (foreground) {
                    stopListening()
                    voiceState = VoiceState.SPEAKING
                    if (!speak(vm.lastReply)) listenNow()
                }
            } else if (vm.speakReplies) {
                speak(vm.lastReply)
            }
        }
    }

    // If a reply could not be written (no internet, busy...), the call goes back to listening instead of freezing.
    LaunchedEffect(vm.thinking) {
        if (voiceMode && !vm.thinking && voiceState == VoiceState.THINKING && vm.replySeq == seqAtSend[0]) {
            delay(1500)
            if (voiceMode && voiceState == VoiceState.THINKING) listenNow()
        }
    }

    // Keep the newest message in view.
    LaunchedEffect(vm.messages.size, vm.thinking) {
        val total = vm.messages.size + (if (vm.thinking) 1 else 0)
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
            }
            Box(
                modifier = Modifier.size(42.dp).clip(CircleShape).background(WarmCoral.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Text(profile.type.emoji, fontSize = 22.sp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(profile.characterName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
                Text(
                    if (vm.thinking) "typing\u2026" else profile.type.label.substringBefore(" (") + " \u00B7 online",
                    color = if (vm.thinking) NeonCyan else TextSecondary, fontSize = 11.sp, maxLines = 1
                )
            }
            IconButton(onClick = {
                val turnOn = !vm.speakReplies
                vm.setSpeak(turnOn)
                if (!turnOn) tts.stop()
            }) {
                Icon(
                    imageVector = if (vm.speakReplies) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                    contentDescription = "Speak replies",
                    tint = if (vm.speakReplies) NeonCyan else TextSecondary
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Menu", tint = TextPrimary)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Edit profile") }, onClick = { menuOpen = false; showEdit = true })
                    DropdownMenuItem(text = { Text("Clear this chat") }, onClick = { menuOpen = false; showClear = true })
                    DropdownMenuItem(text = { Text("Privacy") }, onClick = { menuOpen = false; showPrivacy = true })
                    DropdownMenuItem(text = { Text("Delete all my data") }, onClick = { menuOpen = false; showDelete = true })
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))

        // Text / Voice
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            FilterChip(
                selected = !voiceMode,
                onClick = { if (voiceMode) leaveVoice() },
                label = { Text("\uD83D\uDCAC Text") }
            )
            FilterChip(
                selected = voiceMode,
                onClick = { if (!voiceMode) requestVoice() },
                label = { Text("\uD83C\uDF99 Voice") }
            )
        }

        if (voiceMode) {
            CompanionVoicePanel(
                profile = profile,
                state = voiceState,
                heard = heard,
                lastReply = vm.lastReply,
                notice = voiceNote ?: vm.notice,
                onOrbTap = { onOrbTap() },
                onToggleMute = {
                    if (voiceState == VoiceState.PAUSED) { voiceNote = null; troubles[0] = 0; listenNow() }
                    else { stopListening(); tts.stop(); voiceState = VoiceState.PAUSED }
                },
                onKeyboard = { leaveVoice() },
                onEnd = { leaveVoice(); onBack() },
                modifier = Modifier.weight(1f)
            )
        } else {
        // Messages
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (vm.messages.isEmpty() && !vm.thinking) {
                Text(
                    "Say hi to ${profile.characterName} \uD83D\uDC97",
                    color = TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp)
            ) {
                items(vm.messages.size) { i ->
                    val m = vm.messages.getOrNull(i)
                    if (m != null) ChatBubble(m)
                }
                if (vm.thinking) {
                    item {
                        ChatBubble(CompanionMessage(fromUser = false, text = profile.characterName + " is typing\u2026"))
                    }
                }
            }
        }

        val notice = vm.notice
        if (notice != null) {
            Text(
                notice,
                color = WarmCoral,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
            )
        }

        // How are you feeling? quick taps
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(MOOD_CHIPS) { (label, text) ->
                AssistChip(
                    onClick = {
                        vm.send(
                            text,
                            "The message above was a quick feeling button written in English. Reply in $primaryLang, " +
                                "or in the language the user usually writes in."
                        )
                    },
                    label = { Text(label, fontSize = 12.sp) }
                )
            }
        }

        // Input
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Talk to " + profile.characterName + "\u2026", color = TextSecondary) },
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { sendTyped() }),
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { startListening() }) {
                Icon(Icons.Default.Mic, contentDescription = "Speak", tint = NeonCyan)
            }
            IconButton(onClick = { sendTyped() }) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = WarmCoral)
            }
        }
        }
    }

    if (showEdit) {
        CompanionRegistrationDialog(
            initial = profile,
            onDismiss = { showEdit = false },
            onSave = { updated ->
                vm.saveProfile(updated)
                showEdit = false
            }
        )
    }
    if (showClear) {
        AlertDialog(
            onDismissRequest = { showClear = false },
            title = { Text("Clear this chat?") },
            text = { Text("The conversation, and what ${profile.characterName} remembered about you, will be erased from this phone. Your profile stays.") },
            confirmButton = {
                TextButton(onClick = { vm.clearChat(); showClear = false }) { Text("Clear", color = WarmCoral) }
            },
            dismissButton = { TextButton(onClick = { showClear = false }) { Text("Cancel") } }
        )
    }
    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("Delete all my data?") },
            text = { Text("Your profile, every message and everything ${profile.characterName} remembered about you will be erased from this phone and your companion will be switched off. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    showDelete = false
                    tts.stop()
                    vm.deleteEverything()
                    onBack()
                }) { Text("Delete", color = WarmCoral) }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } }
        )
    }
    if (showPrivacy) {
        AlertDialog(
            onDismissRequest = { showPrivacy = false },
            title = { Text("Your chat is private") },
            text = {
                Text(
                    "Everything is saved only on this phone, encrypted with your phone's secure key.\n\n" +
                        "It is not uploaded for storage, not shared with anyone and not added to the assistant's memory.\n\n" +
                        "To write each reply, your latest messages and a few private notes ${profile.characterName} keeps about you are sent to Gemini with your own key. This app keeps no other copy.\n\n" +
                        "Screenshots are blocked here and the chat never shows over the lock screen.\n\n" +
                        "You can delete everything any time from the menu."
                )
            },
            confirmButton = { TextButton(onClick = { showPrivacy = false }) { Text("OK") } }
        )
    }
}
