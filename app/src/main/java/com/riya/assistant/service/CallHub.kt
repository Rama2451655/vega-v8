package com.riya.assistant.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import android.telecom.Call
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.core.content.ContextCompat
import com.riya.assistant.ui.call.CallActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CallPhase { NONE, RINGING, DIALING, ACTIVE, HOLDING, ENDED }

data class CallUi(
    val phase: CallPhase = CallPhase.NONE,
    val incoming: Boolean = true,
    val name: String = "",
    val number: String = "",
    val otherNames: List<String> = emptyList(),
    val startedAt: Long = 0L,
    val connectedAt: Long = 0L,
    val durationMs: Long = 0L,
    val speaker: Boolean = false,
    val muted: Boolean = false,
    val hasService: Boolean = false,   // true when the app is the phone app: hold, conference and video need it
    val canHold: Boolean = false,
    val canMerge: Boolean = false,
    val callCount: Int = 0
)

/** Everything known about a caller: every contact name saved for the number (can be more than one). */
data class CallerInfo(val names: List<String>, val number: String) {
    val primary: String get() = names.firstOrNull().orEmpty()
}

/** One shared place that knows the state of the current call. The call screen and the voice both read it. */
object CallHub {
    private const val CHANNEL = "vega_call_screen"
    private const val NOTIFICATION_ID = 4711
    private val main = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(CallUi())
    val state: StateFlow<CallUi> = _state.asStateFlow()

    fun update(change: (CallUi) -> CallUi) { _state.value = change(_state.value) }

    fun lookup(context: Context, raw: String): CallerInfo {
        val clean = raw.filter { it.isDigit() || it == '+' }
        if (clean.isBlank()) return CallerInfo(emptyList(), "")
        val names = LinkedHashSet<String>()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            runCatching {
                val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(clean))
                context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
                    while (c.moveToNext()) c.getString(0)?.trim()?.takeIf { it.isNotBlank() }?.let { names.add(it) }
                }
            }
        }
        return CallerInfo(names.toList(), clean)
    }

    fun ringing(context: Context, info: CallerInfo) {
        update {
            CallUi(
                phase = CallPhase.RINGING, incoming = true, name = info.primary, number = info.number,
                otherNames = info.names.drop(1), startedAt = System.currentTimeMillis()
            )
        }
        launchScreen(context)
    }

    /** The assistant (or the phone) is placing a call: show the outgoing call screen on top of the dialer. */
    fun beginOutgoing(context: Context, name: String, number: String) {
        val info = if (name.isBlank()) lookup(context, number) else CallerInfo(listOf(name), number)
        update {
            CallUi(
                phase = CallPhase.DIALING, incoming = false, name = info.primary, number = number,
                otherNames = info.names.drop(1), startedAt = System.currentTimeMillis()
            )
        }
        main.postDelayed({ if (_state.value.phase == CallPhase.DIALING) launchScreen(context) }, 900L)
    }

    /** From the phone-state broadcast. */
    fun onPhoneState(context: Context, offHook: Boolean) {
        val s = _state.value
        if (offHook) {
            if (s.phase == CallPhase.RINGING) {
                update { it.copy(phase = CallPhase.ACTIVE, connectedAt = System.currentTimeMillis()) }
            }
            return
        }
        // Ignore a late "idle" from the previous call right after we started a new outgoing one.
        if (s.phase == CallPhase.DIALING && System.currentTimeMillis() - s.startedAt < 2_500L) return
        ended(context)
    }

    fun fromTelecom(context: Context, call: Call) {
        val handle = call.details?.handle?.schemeSpecificPart.orEmpty()
        val s = _state.value
        val idle = s.phase == CallPhase.NONE || s.phase == CallPhase.ENDED
        when (call.state) {
            Call.STATE_RINGING -> if (s.phase != CallPhase.RINGING) ringing(context, lookup(context, handle))
            Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_NEW ->
                if (idle) beginOutgoing(context, "", handle) else update { it.copy(phase = CallPhase.DIALING) }
            Call.STATE_ACTIVE -> {
                if (idle) ringing(context, lookup(context, handle))
                update { it.copy(phase = CallPhase.ACTIVE, connectedAt = if (it.connectedAt == 0L) System.currentTimeMillis() else it.connectedAt) }
            }
            Call.STATE_HOLDING -> update { it.copy(phase = CallPhase.HOLDING) }
            else -> {}
        }
    }

    /** Reads every live call from the phone-app service: hold / conference possibilities and the true foreground state. */
    fun refresh(svc: android.telecom.InCallService) {
        val calls = svc.calls
        val live = calls.firstOrNull { it.state == Call.STATE_ACTIVE } ?: calls.firstOrNull { it.state == Call.STATE_HOLDING }
        val canHold = live?.details?.let { it.can(Call.Details.CAPABILITY_HOLD) || it.can(Call.Details.CAPABILITY_SUPPORT_HOLD) } == true
        val canMerge = calls.any { it.conferenceableCalls.isNotEmpty() || it.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) }
        update {
            val phase = when {
                it.phase != CallPhase.ACTIVE && it.phase != CallPhase.HOLDING -> it.phase
                calls.any { c -> c.state == Call.STATE_ACTIVE } -> CallPhase.ACTIVE
                calls.any { c -> c.state == Call.STATE_HOLDING } -> CallPhase.HOLDING
                else -> it.phase
            }
            it.copy(phase = phase, hasService = true, canHold = canHold, canMerge = canMerge, callCount = calls.size)
        }
    }

    fun ended(context: Context) {
        val s = _state.value
        if (s.phase == CallPhase.NONE || s.phase == CallPhase.ENDED) return
        val now = System.currentTimeMillis()
        update { it.copy(phase = CallPhase.ENDED, durationMs = if (it.connectedAt > 0) now - it.connectedAt else 0L) }
        runCatching { (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFICATION_ID) }
        main.postDelayed({ if (_state.value.phase == CallPhase.ENDED) clear() }, 4_000L)
    }

    fun clear() { _state.value = CallUi() }

    fun launchScreen(context: Context) {
        val app = context.applicationContext
        val intent = Intent(app, CallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        // Works even when the phone is locked or another app is open: a full-screen notification.
        runCatching {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Call screen", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) }
                )
            }
            val pi = PendingIntent.getActivity(app, 7, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val st = _state.value
            val title = st.name.ifBlank { st.number.ifBlank { "Unknown caller" } }
            nm.notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(app, CHANNEL)
                    .setSmallIcon(android.R.drawable.sym_call_incoming)
                    .setContentTitle(title)
                    .setContentText(if (st.incoming) "Incoming call" else "Calling")
                    .setCategory(NotificationCompat.CATEGORY_CALL)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setOngoing(true)
                    .setSilent(true)
                    .setContentIntent(pi)
                    .setFullScreenIntent(pi, true)
                    .build()
            )
        }
        if (Settings.canDrawOverlays(app)) runCatching { app.startActivity(intent) }
    }
}

/** What the assistant says about a call. Short, natural sentences, like Siri's "announce calls". */
object CallPhrases {
    fun speakable(name: String): String =
        name.replace("&", " and ").replace("_", " ")
            .replace(Regex("[^\\p{L}\\p{N}\\s.'-]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    /** 9876543210 becomes "98765, 43210": commas make the voice pause like a person reading a number. */
    fun digits(number: String): String {
        val d = number.filter { it.isDigit() }
        val core = if (d.length > 10) d.takeLast(10) else d
        val prefix = if (d.length > 10) "plus ${d.dropLast(10).toCharArray().joinToString(" ")}, " else ""
        val groups = if (core.length == 10) listOf(core.take(5), core.drop(5)) else core.chunked(3)
        val body = groups.joinToString(", ") { g -> g.toCharArray().joinToString(" ") }
        return prefix + body
    }

    private fun who(info: CallerInfo): String = when {
        info.names.isNotEmpty() -> speakable(info.primary).ifBlank { "Someone" }
        info.number.isBlank() -> "Unknown caller"
        else -> "An unknown number, ${digits(info.number)},"
    }

    private fun join(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        2 -> "${items[0]} and ${items[1]}"
        else -> items.dropLast(1).joinToString(", ") + ", and " + items.last()
    }

    fun first(info: CallerInfo): String {
        val extra = if (info.names.size > 1)
            " This number is also saved as ${join(info.names.drop(1).take(2).map { speakable(it) })}." else ""
        return "${who(info)} is calling.$extra"
    }

    fun repeats(info: CallerInfo): List<String> {
        val w = if (info.names.isEmpty() && info.number.isNotBlank()) "That number" else who(info)
        return listOf(
            "$w is still calling. Say answer, or decline.",
            "$w is calling again. Would you like to answer?",
            "Still $w. Answer, or decline?"
        )
    }
}

/** Answer, hang up, speaker and mute: through the phone-app service when the app is the phone app, otherwise the plain Android calls. */
object CallActions {
    private fun telecom(c: Context) = c.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager
    private fun granted(c: Context) =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED

    fun answer(c: Context): Boolean {
        if (NexaInCallService.instance?.answerRingingCallNow() == true) return true
        return runCatching { if (!granted(c)) false else { telecom(c).acceptRingingCall(); true } }.getOrDefault(false)
    }

    fun hangUp(c: Context): Boolean {
        if (NexaInCallService.instance?.endCurrentCallNow() == true) return true
        @Suppress("DEPRECATION")
        return runCatching { Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && granted(c) && telecom(c).endCall() }.getOrDefault(false)
    }

    /** Hold, resume and conference need the app to be the default phone app (Android only gives those to it). */
    fun hold(): Boolean = NexaInCallService.instance?.holdNow() == true
    fun unhold(): Boolean = NexaInCallService.instance?.unholdNow() == true
    fun merge(): Boolean = NexaInCallService.instance?.mergeNow() == true

    fun isDefaultPhone(c: Context): Boolean = runCatching { telecom(c).defaultDialerPackage == c.packageName }.getOrDefault(false)

    /** The system screen that asks the person to make this app the phone app; null when it already is. */
    fun defaultPhoneIntent(c: Context): Intent? {
        if (isDefaultPhone(c)) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = c.getSystemService(android.app.role.RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_DIALER)) rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_DIALER) else null
        } else {
            Intent(android.telecom.TelecomManager.ACTION_CHANGE_DEFAULT_DIALER)
                .putExtra(android.telecom.TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, c.packageName)
        }
    }

    /** Video: opens the person's WhatsApp chat and taps its "Video call" button (needs the Accessibility service). */
    fun video(c: Context, number: String): Boolean {
        val digits = number.filter { it.isDigit() }
        if (digits.length < 7) return false
        val phone = if (digits.length == 10) "91$digits" else digits
        val opened = runCatching {
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$phone")).setPackage("com.whatsapp").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        if (!opened) return false
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            val line = Regex("""^\[(\d+)] button "(.*?)"""")
            repeat(5) {
                delay(1_200)
                val a11y = NexaAccessibilityService.instance ?: return@launch
                val id = a11y.agentSnapshot().lines().firstNotNullOfOrNull { l ->
                    line.find(l.trim())?.takeIf { it.groupValues[2].contains("video call", ignoreCase = true) }?.groupValues?.get(1)?.toIntOrNull()
                }
                if (id != null && a11y.agentClick(id)) return@launch
            }
        }
        return true
    }

    /** Voice commands and buttons share this. */
    fun byKind(c: Context, kind: String): Boolean = when (kind) {
        "end" -> hangUp(c)
        "speaker_on" -> { setSpeaker(c, true); true }
        "speaker_off" -> { setSpeaker(c, false); true }
        "mute" -> { setMute(c, true); true }
        "unmute" -> { setMute(c, false); true }
        "hold" -> hold()
        "unhold" -> unhold()
        "merge" -> merge()
        "video" -> video(c, CallHub.state.value.number)
        else -> false
    }

    fun setSpeaker(c: Context, on: Boolean) {
        val ok = NexaInCallService.instance?.setSpeakerNow(on) == true
        if (!ok) runCatching {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            @Suppress("DEPRECATION") run { am.isSpeakerphoneOn = on }
        }
        CallHub.update { it.copy(speaker = on) }
    }

    fun setMute(c: Context, on: Boolean) {
        val ok = NexaInCallService.instance?.setMuteNow(on) == true
        if (!ok) runCatching {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            am.isMicrophoneMute = on
        }
        CallHub.update { it.copy(muted = on) }
    }
}
