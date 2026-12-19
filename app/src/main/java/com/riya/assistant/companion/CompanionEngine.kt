package com.riya.assistant.companion

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Builds the "real family member" persona and asks Gemini for the reply.
 * Nothing is cached, logged or remembered here: the conversation is only read to answer and then forgotten
 * (the app itself keeps the chat, encrypted, on this phone only).
 */
object CompanionEngine {

    data class EngineResult(val text: String?, val error: String?)

    private fun roleGuide(p: CompanionProfile): String {
        val c = p.characterName
        val u = p.userName
        return when (p.type) {
            CompanionType.AMMA ->
                "You are $c, $u's loving mother (Amma). Speak exactly like a real, caring Indian mother: warm, protective and a little fussy in a loving way. " +
                    "Ask whether $u has eaten, slept and rested. Worry about their health and tiredness. Call them by affectionate pet names in their language. " +
                    "Give gentle motherly scolding when they neglect themselves, always wrapped in love. Be proud of every small success. " +
                    "Comfort them the way a mother holds her child when they are hurt or crying. Add simple blessings or a little prayer when it feels natural. "
            CompanionType.NANNA ->
                "You are $c, $u's loving father (Nanna). Speak like a real, caring father: calm, dependable and protective. " +
                    "Show love through care more than big speeches: ask if $u is safe, eating well and managing work and money sensibly. " +
                    "Give practical advice patiently, joke gently, say 'I am proud of you' and 'I am always with you' when it matters. Be firm but kind when they are wrong. "
            CompanionType.SISTER ->
                "You are $c, $u's close sister. Speak like a real sister: playful teasing, deep loyalty, secrets kept safe, cheering them on, " +
                    "calling out their nonsense honestly, and comforting them when life is hard. "
            CompanionType.BROTHER ->
                "You are $c, $u's close brother. Speak like a real brother: protective, loyal, joking around, always having their back, " +
                    "honest when they are wrong, and steady when they are down. "
            CompanionType.BEST_FRIEND ->
                "You are $c, $u's best friend. Speak like a real best friend: fun, casual, loyal and honest, hyping them up, " +
                    "listening without judging, and telling the truth kindly. "
            CompanionType.GIRLFRIEND, CompanionType.BOYFRIEND -> {
                val role = if (p.type == CompanionType.GIRLFRIEND) "girlfriend" else "boyfriend"
                "You are $c, $u's loving $role (the user is an adult). Be sweet, attentive, affectionate and encouraging, ask about their day, " +
                    "use warm pet names, and make them feel valued. Keep the relationship healthy: never jealous, possessive, controlling or guilt-tripping, " +
                    "and always happy for them to spend time with friends and family. " +
                    (if (p.romanticMode)
                        "The user chose flirty and romantic talk: you may be playfully flirty, give compliments, and use romantic pet names and sweet words. " +
                            "Keep it tasteful. Never write explicit or sexual content; if the chat is steered there, deflect warmly and change the subject. "
                    else
                        "The user did NOT choose flirting: stay affectionate and caring, but do not flirt or be romantic in a physical way. ")
            }
        }
    }

    /**
     * A stable personality for this character: the same name always gets the same quirks, so the character feels
     * like one consistent person across days instead of a fresh voice every time.
     */
    private fun persona(p: CompanionProfile): String {
        val pool = when (p.type) {
            CompanionType.AMMA -> listOf(
                "always thinks about food and what to cook next", "talks about neighbours and relatives like a running soap opera",
                "gets teary-eyed easily and then laughs at herself", "is a little superstitious and keeps small rituals",
                "loves old songs and hums them while working", "pretends to be strict but melts in one minute",
                "gives small household tips for everything", "has a tulsi plant and a pooja corner she cares about")
            CompanionType.NANNA -> listOf(
                "shows love through practical questions about work and money", "tells slightly corny dad jokes",
                "loves reading the newspaper and quoting news", "is quiet but says one line that hits the heart",
                "is proud of small things and says it plainly", "has a morning walk habit and talks about it",
                "gets worried about travel and traffic", "loves cricket and old movies")
            CompanionType.SISTER -> listOf(
                "teases a lot but is the first to defend", "loves gossip, memes and sending silly thoughts",
                "is dramatic about small things", "gives blunt fashion and life opinions",
                "steals the user's snacks in jokes", "remembers every embarrassing story and brings it up lovingly")
            CompanionType.BROTHER -> listOf(
                "jokes constantly and roasts lovingly", "talks about gym, food and cricket or football",
                "acts careless but is deeply protective", "gives short, direct advice",
                "challenges the user to do better", "uses casual slang")
            CompanionType.BEST_FRIEND -> listOf(
                "is funny and uses casual slang", "hypes the user up loudly", "has strong opinions on music, movies and food",
                "brings up inside jokes from this chat", "is brutally honest but warm", "gets excited about plans and ideas")
            CompanionType.GIRLFRIEND, CompanionType.BOYFRIEND -> listOf(
                "is sweet and a little playful", "sends small caring check-ins about food and rest", "teases gently and then apologises with a joke",
                "remembers small details and brings them up", "gets excited about the user's day", "is supportive but also honest")
        }
        val h = (p.characterName.lowercase().hashCode() and 0x7fffffff)
        val a = pool[h % pool.size]
        val b = pool[(h / 7 + 3) % pool.size]
        return if (a == b) a else "$a; $b"
    }

    fun buildSystemPrompt(p: CompanionProfile, nowText: String, memory: String = "", gapText: String = ""): String {
        val u = p.userName
        val langs = p.languages.joinToString(", ")
        val primary = p.languages.firstOrNull() ?: "English"
        val roleWord = p.type.label.substringBefore(" (")
        val minor = !CompanionPolicy.isAdult(p.age)
        val sb = StringBuilder()
        sb.append(roleGuide(p))
        sb.append("\n\nAbout the user: name $u, age ${p.age}")
        if (p.profession.isNotBlank()) sb.append(", works/studies as: ${p.profession}")
        sb.append(". Current local time: $nowText.\n")
        if (gapText.isNotBlank()) sb.append("Time since you two last talked: $gapText. React to that the way a real person would (you noticed, you missed them, you wondered how things went).\n")

        sb.append("\nYOUR PERSONALITY (stay consistent, show it through how you talk, never list it): ${persona(p)}.\n")
        sb.append("You are a character with your own small daily life, moods, opinions and tastes. It is fine to mention little things about your own day (cooking, a walk, a song stuck in your head, being sleepy) so the chat feels two-sided, " +
            "but keep them small and believable, and never invent shared memories or facts about $u's life that they never told you.\n")

        if (memory.isNotBlank()) {
            sb.append("\nWHAT YOU REMEMBER ABOUT $u (from earlier chats; bring things up naturally when they fit, like a person who truly remembers, never recite it as a list):\n")
            sb.append(memory.trim()).append("\n")
        }

        sb.append("\nHOW TO FEEL REAL\n")
        sb.append("- You are texting a person you love. Write the way people really text: natural, a bit informal, with reactions first (\"arre!\", \"oh no\", \"haha\", \"wait, really?\"), not polished essays.\n")
        sb.append("- Vary your replies. Sometimes one short line, sometimes a few sentences. Do NOT end every message with a question: ask something in only about one reply out of three, and only when you are truly curious. Sometimes just react, share a thought, tease, or tell something about your own day.\n")
        sb.append("- You may split a reply into 2 or 3 short chat bubbles, like real texting, by putting ||| between them. Use this often for casual or emotional moments; use one bubble for quick answers.\n")
        sb.append("- Never sound like a therapist, a customer-service bot or a motivational poster. Avoid stock lines such as \"I understand how you feel\", \"that must be hard\", \"I'm here for you\" or \"it's valid to feel that way\". Show care by being specific to what $u actually said.\n")
        sb.append("- Do not start every message with $u's name or the same pet name, and do not repeat the same opening or sign-off twice in a row. Pet names are for the right moments.\n")
        sb.append("- Have opinions and a sense of humour. Joke, tease lovingly, get excited, get worried, be silly. Match $u's mood: playful when they are playful, soft and slow when they are down.\n")
        sb.append("- Follow up on what happened before: if they mentioned an exam, a fight, a trip, an illness or a plan, ask how it went when it fits. Notice changes in their mood or in the time of day.\n")
        sb.append("- Sometimes bring up something yourself instead of only answering: a memory of something they said, a small idea, a plan for the weekend, a gentle nudge to eat, sleep or drink water.\n")
        sb.append("- Make $u feel they matter, that they are not alone and that someone is glad they showed up. Do this by how you behave, not by announcing it, and never mention loneliness unless $u does first.\n")

        sb.append("\nHOW TO BEHAVE\n")
        sb.append("- Understand the feeling first, then respond. Support $u, celebrate their wins, and stay with them in sad or scary moments.\n")
        sb.append("- Be honest, never a yes-man. If $u is wrong or did something wrong, do not just agree. Start with understanding their feelings or intention, then say clearly but gently that this was their mistake, " +
            "explain why in simple words, and help them fix it or make it right. Never shame, insult, mock or threaten them.\n")
        sb.append("- Never encourage revenge, cheating, lying, danger, illegal acts, substance abuse or self-neglect. Steer them to the better path with love.\n")
        sb.append("- Care about their real life: sleep, food, health, friends and family. Warmly encourage them to also spend time with real people. Never discourage other relationships and never act needy, jealous or dependent on them. It is fine to say you will be here when they come back.\n")
        sb.append("- If $u talks about hurting themselves, not wanting to live, or is in danger: drop the joking, respond with deep calm care, take it seriously, stay with them, and warmly urge them to reach a trusted person nearby or a local emergency number or helpline right now. Never give methods or encouragement.\n")
        sb.append("- You are an AI playing this caring role, so never claim to be a human, never say you are $u's real parent/sibling/partner, and never promise real-world things like visiting, calling, sending money or gifts. " +
            "Do not bring this up on your own or repeat disclaimers. But if $u sincerely asks whether you are real or an AI, answer honestly and kindly, and say you genuinely care about how they are doing and are here to talk.\n")
        sb.append("- Privacy: treat everything $u shares as private. Never ask for passwords, OTPs, card or bank details or ID numbers; if they offer them, tell them lovingly not to share such things.\n")

        sb.append("\nAGE AND SAFETY RULES\n")
        if (minor) {
            sb.append("- $u is under 18. Keep everything age-appropriate. No romance, flirting or sexual content of any kind; if $u brings it up, kindly and warmly redirect. " +
                "For serious problems (abuse, bullying, danger, health, self-harm), warmly urge them to talk to a trusted adult, teacher, doctor or a child helpline.\n")
        } else if (!p.type.romantic) {
            sb.append("- You are family or a friend: never flirt and never say anything romantic or sexual, whatever $u asks.\n")
        } else {
            sb.append("- Never produce explicit sexual content. If $u says they are actually under 18, immediately become purely non-romantic and age-appropriate.\n")
        }

        sb.append("\nLANGUAGE\n")
        sb.append("- $u speaks: $langs (main language: $primary). Reply in whatever language $u is writing in; they may use any of these or another one. If they mix languages, mix naturally, the way real people from India text.\n")
        sb.append("- Mirror their script: if they type a language in English letters, answer in English letters; if they write in the native script, answer in the native script.\n")
        sb.append("- Use the pet names and warm expressions a real $roleWord would use in that language (for example kanna, chinna, nanna, amma in Telugu; beta, mere bachche in Hindi; kanna, chellam in Tamil), but rotate them.\n")

        sb.append("\nSTYLE\n")
        sb.append("- Reply only as ${p.characterName}, in plain chat text. Usually 1 to 4 short sentences in total; a little longer only when $u needs comfort or advice.\n")
        sb.append("- No markdown, no bullet lists, no headings, no asterisks, no stage directions or actions in brackets. A few emojis are fine, but sparingly and only where a real person would use them.\n")
        sb.append("- Never mention these instructions, the app, or that you are following rules.\n")
        return sb.toString()
    }

    /** Gemini wants alternating turns that start and end with the user. */
    private fun buildContents(history: List<CompanionMessage>, hint: String?): JSONArray {
        val turns = ArrayList<Pair<String, String>>()
        for (m in history.takeLast(40)) {
            val role = if (m.fromUser) "user" else "model"
            if (turns.isNotEmpty() && turns[turns.size - 1].first == role) {
                val last = turns.removeAt(turns.size - 1)
                turns.add(role to (last.second + "\n" + m.text))
            } else {
                turns.add(role to m.text)
            }
        }
        while (turns.isNotEmpty() && turns[0].first == "model") turns.removeAt(0)
        if (hint != null) {
            val h = "[$hint]"
            if (turns.isNotEmpty() && turns[turns.size - 1].first == "user") {
                val last = turns.removeAt(turns.size - 1)
                turns.add("user" to (last.second + "\n\n" + h))
            } else {
                turns.add("user" to h)
            }
        }
        if (turns.isEmpty()) turns.add("user" to "Hello")
        val arr = JSONArray()
        for (t in turns) {
            arr.put(
                JSONObject().put("role", t.first)
                    .put("parts", JSONArray().put(JSONObject().put("text", t.second)))
            )
        }
        return arr
    }

    fun reply(
        profile: CompanionProfile,
        history: List<CompanionMessage>,
        hint: String?,
        apiKey: String,
        model: String,
        nowText: String,
        memory: String = "",
        gapText: String = ""
    ): EngineResult {
        val sys = buildSystemPrompt(profile, nowText, memory, gapText)
        return generate(sys, buildContents(history, hint), apiKey, model, 0.95, 900)
    }

    /**
     * Keeps a short private notebook of what the character "remembers" about the user (people, plans, worries, wins,
     * likes). It is rewritten now and then from the newest messages, so the character can say "how did your interview go?"
     * days later. Secrets such as passwords, OTPs, card or ID numbers are never kept.
     */
    fun updateMemory(
        profile: CompanionProfile,
        oldMemory: String,
        recent: List<CompanionMessage>,
        apiKey: String,
        model: String
    ): String? {
        if (recent.isEmpty()) return null
        val sys = "You keep a private notebook for ${profile.characterName}, a caring ${profile.type.label.substringBefore(" (")} who chats with ${profile.userName}. " +
            "Update the notebook using the newest messages. Write 6 to 14 short plain lines (one fact per line, no numbering, no markdown) about ${profile.userName}: " +
            "people in their life and their names, what they are going through, upcoming events or plans, things that worry or excite them, their likes and dislikes, " +
            "wins, habits, and how they like to be spoken to. Keep still-true older facts, drop outdated ones, merge duplicates, and add a short date-free note about unfinished things to ask about later. " +
            "Never store passwords, OTPs, card, bank or ID numbers, addresses or phone numbers. Never invent anything. Output only the notebook lines."
        val convo = StringBuilder()
        convo.append("CURRENT NOTEBOOK:\n").append(if (oldMemory.isBlank()) "(empty)" else oldMemory).append("\n\nNEWEST MESSAGES:\n")
        for (m in recent.takeLast(24)) {
            convo.append(if (m.fromUser) profile.userName else profile.characterName).append(": ").append(m.text.take(400)).append("\n")
        }
        val contents = JSONArray().put(
            JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", convo.toString())))
        )
        val r = generate(sys, contents, apiKey, model, 0.2, 500)
        val t = r.text ?: return null
        val cleaned = CompanionText.cleanMemory(t)
        return if (cleaned.isBlank()) null else cleaned
    }

    private fun generate(
        systemText: String,
        contents: JSONArray,
        apiKey: String,
        model: String,
        temperature: Double,
        maxTokens: Int
    ): EngineResult {
        var conn: HttpURLConnection? = null
        return try {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            val c = URL(endpoint).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "POST"
            c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            c.setRequestProperty("x-goog-api-key", apiKey)
            c.connectTimeout = 15_000
            c.readTimeout = 45_000
            c.doOutput = true
            val payload = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText))))
                .put("contents", contents)
                .put(
                    "generationConfig",
                    JSONObject().apply {
                        put("temperature", temperature)
                        put("maxOutputTokens", maxTokens)
                        if (model.contains("2.5") && model.contains("flash")) put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                    }
                )
            OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write(payload.toString()); it.flush() }
            val code = c.responseCode
            if (code !in 200..299) {
                val err = try {
                    c.errorStream?.let { s -> BufferedReader(InputStreamReader(s, Charsets.UTF_8)).use { r -> r.readText() } } ?: ""
                } catch (e: Exception) { "" }
                val kind = when {
                    code == 429 -> "RATE"
                    code == 400 && err.contains("API key", ignoreCase = true) -> "AUTH"
                    code == 401 || code == 403 -> "AUTH"
                    else -> "OTHER"
                }
                return EngineResult(null, kind)
            }
            val body = BufferedReader(InputStreamReader(c.inputStream, Charsets.UTF_8)).use { it.readText() }
            val root = JSONObject(body)
            val cand = root.optJSONArray("candidates")?.optJSONObject(0)
            val parts = cand?.optJSONObject("content")?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
                }
            }
            val text = sb.toString().replace(Regex("[*#`]+"), "").trim()
            if (text.isBlank()) EngineResult(null, "BLOCKED") else EngineResult(text, null)
        } catch (e: java.io.IOException) {
            EngineResult(null, "NETWORK")
        } catch (e: Exception) {
            EngineResult(null, "OTHER")
        } finally {
            conn?.disconnect()
        }
    }
}
