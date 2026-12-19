package com.riya.assistant.companion

import android.content.Context
import com.riya.assistant.core.KeystoreCryptoManager
import org.json.JSONArray
import org.json.JSONObject
import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.riya.assistant.core.SettingsDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// --- Merged from CompanionStore.kt ---
/**
 * Everything Loneliness mode keeps lives ONLY inside this app, in a private file, encrypted with the phone's
 * hardware-backed Keystore key (AES-GCM). Nothing is written to shared storage, logs, the reply cache or the
 * assistant's long-term memory, and the app has allowBackup=false, so it never leaves the phone in a backup either.
 */
object CompanionStore {
    private const val PREFS = "companion_private_v1"
    private const val K_ENABLED = "enabled"
    private const val K_SPEAK = "speak"
    private const val K_PROFILE = "profile_enc"
    private const val K_CHAT = "chat_enc"
    private const val K_MEMORY = "memory_enc"
    private const val MAX_MESSAGES = 200

    private val crypto: KeystoreCryptoManager by lazy { KeystoreCryptoManager() }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(K_ENABLED, false)

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(K_ENABLED, on).apply()
    }

    fun isSpeakOn(ctx: Context): Boolean = prefs(ctx).getBoolean(K_SPEAK, true)

    fun setSpeakOn(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(K_SPEAK, on).apply()
    }

    fun loadProfile(ctx: Context): CompanionProfile? {
        val enc = prefs(ctx).getString(K_PROFILE, null) ?: return null
        val raw = crypto.decrypt(enc)
        if (raw.isBlank()) return null
        return try {
            val o = JSONObject(raw)
            val langs = o.optJSONArray("languages")
            val list = ArrayList<String>()
            if (langs != null) {
                for (i in 0 until langs.length()) {
                    val n = langs.optString(i)
                    if (n.isNotBlank()) list.add(n)
                }
            }
            val type = try {
                CompanionType.valueOf(o.optString("type", CompanionType.AMMA.name))
            } catch (e: IllegalArgumentException) {
                CompanionType.AMMA
            }
            CompanionPolicy.sanitize(
                CompanionProfile(
                    userName = o.optString("userName"),
                    characterName = o.optString("characterName"),
                    type = type,
                    age = o.optInt("age", 0),
                    languages = if (list.isEmpty()) listOf("English") else list,
                    profession = o.optString("profession"),
                    romanticMode = o.optBoolean("romantic", false)
                )
            )
        } catch (e: Exception) {
            null
        }
    }

    fun saveProfile(ctx: Context, p: CompanionProfile) {
        val o = JSONObject()
            .put("userName", p.userName)
            .put("characterName", p.characterName)
            .put("type", p.type.name)
            .put("age", p.age)
            .put("languages", JSONArray(p.languages))
            .put("profession", p.profession)
            .put("romantic", p.romanticMode)
        val enc = crypto.encrypt(o.toString())
        if (enc.isNotBlank()) prefs(ctx).edit().putString(K_PROFILE, enc).apply()
    }

    fun loadMessages(ctx: Context): List<CompanionMessage> {
        val enc = prefs(ctx).getString(K_CHAT, null) ?: return emptyList()
        val raw = crypto.decrypt(enc)
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<CompanionMessage>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val text = o.optString("t")
                if (text.isBlank()) continue
                out.add(CompanionMessage(o.optBoolean("u", false), text, o.optLong("ts", 0L)))
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun saveMessages(ctx: Context, list: List<CompanionMessage>) {
        val arr = JSONArray()
        list.takeLast(MAX_MESSAGES).forEach { m ->
            arr.put(JSONObject().put("u", m.fromUser).put("t", m.text).put("ts", m.time))
        }
        val enc = crypto.encrypt(arr.toString())
        if (enc.isNotBlank()) prefs(ctx).edit().putString(K_CHAT, enc).apply()
    }

    /** What the character remembers about the user (short notes), encrypted like the chat. */
    fun loadMemory(ctx: Context): String {
        val enc = prefs(ctx).getString(K_MEMORY, null) ?: return ""
        return try { crypto.decrypt(enc) } catch (e: Exception) { "" }
    }

    fun saveMemory(ctx: Context, notes: String) {
        if (notes.isBlank()) { prefs(ctx).edit().remove(K_MEMORY).apply(); return }
        val enc = crypto.encrypt(notes)
        if (enc.isNotBlank()) prefs(ctx).edit().putString(K_MEMORY, enc).apply()
    }

    fun clearChat(ctx: Context) {
        prefs(ctx).edit().remove(K_CHAT).remove(K_MEMORY).apply()
    }

    /** Deletes the profile, the conversation and every setting of this mode. */
    fun wipe(ctx: Context) {
        prefs(ctx).edit().clear().apply()
    }
}

// --- Merged from CompanionViewModel.kt ---
class CompanionViewModel(app: Application) : AndroidViewModel(app) {
    private val appCtx = app.applicationContext
    private val settingsStore = SettingsDataStore(app, KeystoreCryptoManager())

    var profile by mutableStateOf<CompanionProfile?>(null)
        private set
    var enabled by mutableStateOf(false)
        private set
    var speakReplies by mutableStateOf(true)
        private set
    var thinking by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    val messages = mutableStateListOf<CompanionMessage>()

    /** Goes up each time a complete reply (all its bubbles) has arrived; the screen reads [lastReply] aloud then. */
    var replySeq by mutableStateOf(0)
        private set
    var lastReply by mutableStateOf("")
        private set
    var lastReplyAt by mutableStateOf(0L)
        private set

    private var lastGreetAt = 0L
    private var memory = ""
    private var userMsgsSinceMemory = 0
    private var memoryBusy = false

    init {
        profile = CompanionStore.loadProfile(appCtx)
        enabled = CompanionStore.isEnabled(appCtx) && profile != null
        speakReplies = CompanionStore.isSpeakOn(appCtx)
        messages.addAll(CompanionStore.loadMessages(appCtx))
        memory = CompanionStore.loadMemory(appCtx)
    }

    fun saveProfile(p: CompanionProfile) {
        val safe = CompanionPolicy.sanitize(p)
        CompanionStore.saveProfile(appCtx, safe)
        CompanionStore.setEnabled(appCtx, true)
        profile = safe
        enabled = true
    }

    fun setCompanionEnabled(on: Boolean) {
        enabled = on && profile != null
        CompanionStore.setEnabled(appCtx, enabled)
    }

    fun setSpeak(on: Boolean) {
        speakReplies = on
        CompanionStore.setSpeakOn(appCtx, on)
    }

    fun postNotice(text: String?) {
        notice = text
    }

    fun send(text: String, hint: String? = null) {
        val clean = text.trim()
        if (clean.isEmpty() || thinking || profile == null) return
        notice = null
        messages.add(CompanionMessage(fromUser = true, text = clean))
        userMsgsSinceMemory++
        persist()
        request(hint)
    }

    /** Welcomes the user back when the chat is new or has been quiet for a few hours. */
    fun greetIfNeeded() {
        val p = profile ?: return
        if (!enabled || thinking) return
        val now = System.currentTimeMillis()
        if (now - lastGreetAt < 30 * 60 * 1000L) return
        val last = messages.lastOrNull()
        val quiet = last == null || now - last.time > 3 * 60 * 60 * 1000L
        if (!quiet) return
        lastGreetAt = now
        val first = last == null
        val roleWord = p.type.label.substringBefore(" (")
        val hint = "The user just opened the app" + (if (first) " for the very first time. " else " after some time away. ") +
            "Greet them warmly in your own natural words as their $roleWord, suited to the time of day. " +
            (if (first) "Introduce yourself by name very briefly, in a relaxed natural way, and ask something light to get chatting. "
            else "Welcome them back like a person who noticed they were away, and if something unfinished from earlier (a plan, a worry, an exam, a trip) comes to mind, ask how it went instead of a generic how-are-you. ") +
            "Keep it to 1 to 3 short sentences, you may use ||| to split it into two bubbles, and do not mention these instructions."
        request(hint)
    }

    private fun request(hint: String?) {
        val p = profile ?: return
        thinking = true
        val snapshot = messages.toList()
        // time since the previous message (the one before the user's newest), so the character can notice an absence
        val prevTime = snapshot.dropLast(if (snapshot.lastOrNull()?.fromUser == true) 1 else 0).lastOrNull()?.time
        val gapText = if (prevTime == null || prevTime <= 0L) "" else CompanionText.gapWords(System.currentTimeMillis() - prevTime)
        val memNow = memory
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val key = try { settingsStore.getDecryptedApiKey() } catch (e: Exception) { "" }
                val model = try { settingsStore.settingsFlow.first().geminiModel } catch (e: Exception) { "gemini-2.5-flash" }
                if (key.isBlank()) {
                    CompanionEngine.EngineResult(null, "NO_KEY")
                } else {
                    val now = SimpleDateFormat("EEEE, h:mm a", Locale.getDefault()).format(Date())
                    CompanionEngine.reply(p, snapshot, hint, key, model, now, memNow, gapText)
                }
            }
            val reply = result.text
            if (reply != null) {
                // Like real texting: a few short bubbles, each after a small "typing" pause.
                val bubbles = CompanionText.splitBubbles(reply).ifEmpty { listOf(reply) }
                bubbles.forEachIndexed { i, b ->
                    if (i > 0) delay(CompanionText.typingDelayMs(b))
                    messages.add(CompanionMessage(fromUser = false, text = b))
                    persist()
                }
                lastReply = bubbles.joinToString(" ")
                lastReplyAt = System.currentTimeMillis()
                replySeq++
                maybeUpdateMemory()
            } else {
                notice = when (result.error) {
                    "NO_KEY" -> "Add your Gemini key in Settings so I can talk with you."
                    "NETWORK" -> "I can't reach the internet right now. Please try again in a moment."
                    "RATE" -> "I'm a little busy right now. Please try again in a moment."
                    "AUTH" -> "The Gemini key in Settings was not accepted. Please check it."
                    "BLOCKED" -> "I couldn't put that into words. Could you say it another way?"
                    else -> "Something went wrong. Please try again."
                }
            }
            thinking = false
        }
    }

    /** Every few messages the character updates its private notes about the user, in the background. */
    private fun maybeUpdateMemory() {
        val p = profile ?: return
        if (memoryBusy || userMsgsSinceMemory < 5) return
        memoryBusy = true
        userMsgsSinceMemory = 0
        val snap = messages.toList()
        val old = memory
        viewModelScope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    val key = try { settingsStore.getDecryptedApiKey() } catch (e: Exception) { "" }
                    if (key.isBlank()) null else {
                        val model = try { settingsStore.settingsFlow.first().geminiModel } catch (e: Exception) { "gemini-2.5-flash" }
                        CompanionEngine.updateMemory(p, old, snap, key, model)
                    }
                }
                if (updated != null) {
                    memory = updated
                    withContext(Dispatchers.IO) { CompanionStore.saveMemory(appCtx, updated) }
                }
            } finally {
                memoryBusy = false
            }
        }
    }

    private fun persist() {
        val snap = messages.toList()
        viewModelScope.launch(Dispatchers.IO) { CompanionStore.saveMessages(appCtx, snap) }
    }

    fun clearChat() {
        messages.clear()
        CompanionStore.clearChat(appCtx)
        memory = ""
        userMsgsSinceMemory = 0
        notice = null
    }

    /** Removes the profile, the conversation and the settings of this mode from the phone. */
    fun deleteEverything() {
        messages.clear()
        CompanionStore.wipe(appCtx)
        memory = ""
        userMsgsSinceMemory = 0
        profile = null
        enabled = false
        notice = null
        lastGreetAt = 0L
    }
}

// --- Merged from CompanionModels.kt ---
/**
 * Loneliness mode: pure data + safety rules. No Android classes in this file so the rules can be unit tested.
 */
enum class CompanionType(val label: String, val emoji: String, val romantic: Boolean) {
    AMMA("Amma (Mother)", "\uD83D\uDC69", false),
    NANNA("Nanna (Father)", "\uD83D\uDC68", false),
    SISTER("Sister", "\uD83D\uDC67", false),
    BROTHER("Brother", "\uD83D\uDC66", false),
    BEST_FRIEND("Best friend", "\uD83E\uDD1D", false),
    GIRLFRIEND("Girlfriend", "\uD83D\uDC97", true),
    BOYFRIEND("Boyfriend", "\uD83D\uDC99", true)
}

data class CompanionLanguage(
    val name: String,
    val nativeName: String,
    val tag: String,
    val script: String
)

val COMPANION_LANGUAGES: List<CompanionLanguage> = listOf(
    CompanionLanguage("English", "English", "en-IN", "latin"),
    CompanionLanguage("Telugu", "\u0C24\u0C46\u0C32\u0C41\u0C17\u0C41", "te-IN", "telugu"),
    CompanionLanguage("Hindi", "\u0939\u093F\u0928\u094D\u0926\u0940", "hi-IN", "devanagari"),
    CompanionLanguage("Tamil", "\u0BA4\u0BAE\u0BBF\u0BB4\u0BCD", "ta-IN", "tamil"),
    CompanionLanguage("Kannada", "\u0C95\u0CA8\u0CCD\u0CA8\u0CA1", "kn-IN", "kannada"),
    CompanionLanguage("Malayalam", "\u0D2E\u0D32\u0D2F\u0D3E\u0D33\u0D02", "ml-IN", "malayalam"),
    CompanionLanguage("Marathi", "\u092E\u0930\u093E\u0920\u0940", "mr-IN", "devanagari"),
    CompanionLanguage("Bengali", "\u09AC\u09BE\u0982\u09B2\u09BE", "bn-IN", "bengali"),
    CompanionLanguage("Gujarati", "\u0A97\u0AC1\u0A9C\u0AB0\u0ABE\u0AA4\u0AC0", "gu-IN", "gujarati"),
    CompanionLanguage("Punjabi", "\u0A2A\u0A70\u0A1C\u0A3E\u0A2C\u0A40", "pa-IN", "gurmukhi"),
    CompanionLanguage("Urdu", "\u0627\u0631\u062F\u0648", "ur-IN", "arabic"),
    CompanionLanguage("Odia", "\u0B13\u0B21\u0B3C\u0B3F\u0B06", "or-IN", "odia"),
    CompanionLanguage("Spanish", "Espa\u00F1ol", "es-ES", "latin"),
    CompanionLanguage("French", "Fran\u00E7ais", "fr-FR", "latin"),
    CompanionLanguage("German", "Deutsch", "de-DE", "latin"),
    CompanionLanguage("Portuguese", "Portugu\u00EAs", "pt-BR", "latin"),
    CompanionLanguage("Arabic", "\u0627\u0644\u0639\u0631\u0628\u064A\u0629", "ar-SA", "arabic"),
    CompanionLanguage("Russian", "\u0420\u0443\u0441\u0441\u043A\u0438\u0439", "ru-RU", "cyrillic"),
    CompanionLanguage("Japanese", "\u65E5\u672C\u8A9E", "ja-JP", "japanese"),
    CompanionLanguage("Korean", "\uD55C\uAD6D\uC5B4", "ko-KR", "korean"),
    CompanionLanguage("Chinese", "\u4E2D\u6587", "zh-CN", "chinese")
)

data class CompanionProfile(
    val userName: String,
    val characterName: String,
    val type: CompanionType,
    val age: Int,
    /** Language names in the order the user picked them; the first one is the main language. */
    val languages: List<String>,
    val profession: String,
    /** Only ever true for an adult (18+) who picked a girlfriend / boyfriend character and ticked the box. */
    val romanticMode: Boolean
)

data class CompanionMessage(
    val fromUser: Boolean,
    val text: String,
    val time: Long = System.currentTimeMillis()
)

object CompanionPolicy {
    const val MIN_AGE = 13
    const val ADULT_AGE = 18
    const val MAX_AGE = 120

    fun isAdult(age: Int): Boolean = age >= ADULT_AGE

    /** Girlfriend / boyfriend characters are for adults only. Everyone 13+ can use the family and friend characters. */
    fun typeAllowed(type: CompanionType, age: Int): Boolean = !type.romantic || isAdult(age)

    fun romanticAllowed(type: CompanionType, age: Int): Boolean = type.romantic && isAdult(age)

    fun allowedTypes(age: Int): List<CompanionType> = CompanionType.values().filter { typeAllowed(it, age) }

    /** Last line of defence: whatever the form sent, a minor never ends up with a romantic character or flirty mode. */
    fun sanitize(p: CompanionProfile): CompanionProfile {
        val safeType = if (typeAllowed(p.type, p.age)) p.type else CompanionType.BEST_FRIEND
        val romantic = p.romanticMode && romanticAllowed(safeType, p.age)
        return p.copy(
            userName = p.userName.trim().take(40),
            characterName = p.characterName.trim().take(40),
            profession = p.profession.trim().take(60),
            type = safeType,
            romanticMode = romantic
        )
    }
}

object CompanionLang {
    fun tagFor(languageName: String?): String =
        COMPANION_LANGUAGES.firstOrNull { it.name == languageName }?.tag ?: "en-IN"

    private fun scriptOf(c: Char): String? {
        val code = c.code
        return when {
            code in 0x0C00..0x0C7F -> "telugu"
            code in 0x0900..0x097F -> "devanagari"
            code in 0x0B80..0x0BFF -> "tamil"
            code in 0x0C80..0x0CFF -> "kannada"
            code in 0x0D00..0x0D7F -> "malayalam"
            code in 0x0980..0x09FF -> "bengali"
            code in 0x0A80..0x0AFF -> "gujarati"
            code in 0x0A00..0x0A7F -> "gurmukhi"
            code in 0x0B00..0x0B7F -> "odia"
            code in 0x0600..0x06FF -> "arabic"
            code in 0x0400..0x04FF -> "cyrillic"
            code in 0x3040..0x30FF -> "japanese"
            code in 0xAC00..0xD7AF -> "korean"
            code in 0x4E00..0x9FFF -> "chinese"
            c.isLetter() && code < 0x250 -> "latin"
            else -> null
        }
    }

    /** Picks the voice language for a reply by looking at which script the reply is written in. */
    fun detectTag(text: String, selected: List<String>): String {
        val counts = HashMap<String, Int>()
        for (ch in text) {
            val s = scriptOf(ch) ?: continue
            counts[s] = (counts[s] ?: 0) + 1
        }
        val best = counts.maxByOrNull { it.value }?.key ?: "latin"
        val chosen = selected.mapNotNull { n -> COMPANION_LANGUAGES.firstOrNull { it.name == n } }
        val match = chosen.firstOrNull { it.script == best }
            ?: COMPANION_LANGUAGES.firstOrNull { it.script == best }
        return match?.tag ?: "en-IN"
    }

    /** Removes emojis and chat symbols so the voice does not read them out. */
    fun speakable(text: String): String =
        text.replace(Regex("[\\p{So}\\p{Sk}\\u200D\\uFE0F*#`~]"), "").replace(Regex("\\s+"), " ").trim()
}

/**
 * Helpers that make the character feel like a person texting: several short bubbles instead of one block,
 * a typing pause that matches the length, and awareness of how long the user has been away.
 * Pure Kotlin, so it is unit tested.
 */
object CompanionText {
    private val SEPARATOR = Regex("""\s*\|{2,}\s*""")

    /** Splits a reply the character wrote as "first bubble ||| second bubble" into at most [max] chat bubbles. */
    fun splitBubbles(raw: String, max: Int = 3): List<String> {
        val parts = raw.split(SEPARATOR).map { it.trim().trim('|').trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return emptyList()
        if (parts.size <= max) return parts
        return parts.take(max - 1) + parts.drop(max - 1).joinToString(" ")
    }

    /** How long the "typing..." pause lasts before a bubble appears: longer text, longer pause. */
    fun typingDelayMs(text: String): Long = (450L + text.length * 20L).coerceIn(600L, 2400L)

    /** Plain words for the time since the last message, or "" when the chat is still fresh. */
    fun gapWords(gapMs: Long): String {
        val min = gapMs / 60_000L
        return when {
            gapMs <= 0L || min < 20L -> ""
            min < 60L -> "about $min minutes"
            min < 24 * 60L -> { val h = (min / 60L).toInt(); if (h == 1) "about an hour" else "about $h hours" }
            min < 48 * 60L -> "since yesterday"
            else -> "${min / (24 * 60L)} days"
        }
    }

    /** Keeps the remembered notes short and free of anything that looks like a secret number. */
    fun cleanMemory(raw: String, maxChars: Int = 1400): String {
        val noSecrets = raw.lines().filterNot { Regex("""\d{6,}""").containsMatchIn(it) }
        return noSecrets.joinToString("\n").replace(Regex("[*#`]+"), "").trim().take(maxChars)
    }
}
