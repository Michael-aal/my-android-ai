package com.michael.myandroidai

import java.util.Locale

data class AssistantCommand(val action: String, val argument: String = "")
data class WhatsAppContactDraft(val contactName: String, val message: String)

/**
 * Android-native port of the original my_ai intent_engine.py.
 * Commands are deliberately explicit; unknown requests are not executed.
 */
object AssistantCommandRouter {
    private val appMentions = listOf(
        "youtube", "facebook", "whatsapp", "instagram", "chrome",
        "telegram", "moviebox", "movie box", "spotify", "gmail", "google maps"
    )
    private val inAppActionPattern = Regex("\\b(search|scroll|swipe|tap|click|type|select|play|pause|find|watch|reel|reels|create|write|comment|draft|add|edit|save|message|reply|send|call|follow|like|subscribe)\\b")

    private fun isCompoundAppTask(normalized: String): Boolean =
        appMentions.any { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(normalized) } &&
            inAppActionPattern.containsMatchIn(normalized)

    fun parse(raw: String): AssistantCommand {
        val text = raw.trim()
            .replace(Regex("(?i)^(?:hey\\s+)?jarvis\\b[, ]*"), "")
            .trim()
        val normalized = text.lowercase(Locale.ROOT)
        if (normalized.isBlank()) return AssistantCommand("empty")

        return when {
            normalized.startsWith("parallel:") -> AssistantCommand("parallel_tasks", text.substringAfter(":", "").trim())
            normalized.startsWith("do these at once:") -> AssistantCommand("parallel_tasks", text.substringAfter("do these at once:", "").trim())
            normalized in setOf("help", "what can you do", "commands") -> AssistantCommand("help")
            normalized in setOf("back", "go back", "press back") -> AssistantCommand("back")
            normalized in setOf("home", "go home", "press home") -> AssistantCommand("home")
            normalized in setOf("open settings", "settings") -> AssistantCommand("settings")
            normalized in setOf("open accessibility settings", "set up app assistance") -> AssistantCommand("accessibility_settings")
            normalized in setOf("what time is it", "time", "tell me the time", "current time") -> AssistantCommand("time")
            normalized in setOf("what is the date", "today's date", "today date", "date") -> AssistantCommand("date")
            normalized in setOf("battery", "check battery", "battery level") -> AssistantCommand("battery")
            normalized == "search" || normalized == "search this" -> AssistantCommand("search", "")
            normalized.startsWith("search the web for ") -> AssistantCommand("search", text.substringAfter("search the web for ", "").trim())
            normalized.startsWith("search for ") -> AssistantCommand("search", text.substringAfter("search for ", "").trim())
            normalized.startsWith("search ") -> AssistantCommand("search", text.substringAfter("search ", "").trim())
            normalized.startsWith("look up ") -> AssistantCommand("search", text.substringAfter("look up ", "").trim())
            normalized.startsWith("google ") -> AssistantCommand("search", text.substringAfter("google ", "").trim())
            normalized in setOf("stay", "stay there", "stop moving", "don't move", "do not move") -> AssistantCommand("robot_stay")
            normalized in setOf("move around", "start moving", "roam around", "move freely") -> AssistantCommand("robot_move")
            normalized in setOf("robot settings", "assistant settings", "change your name") -> AssistantCommand("robot_settings")
            normalized in setOf("what is your name", "what's your name", "who are you") -> AssistantCommand("robot_name")
            normalized.startsWith("save whatsapp contact ") -> AssistantCommand("whatsapp_save_contact", text.substring(22).trim())
            normalized.startsWith("save whatsapp group ") -> AssistantCommand("whatsapp_save_group", text.substring(20).trim())
            normalized in setOf("list saved whatsapp chats", "show saved whatsapp chats") -> AssistantCommand("whatsapp_list_targets")
            normalized.startsWith("forget saved whatsapp chat ") -> AssistantCommand("whatsapp_forget_target", text.substring(27).trim())
            normalized.startsWith("open saved whatsapp chat ") -> AssistantCommand("whatsapp_open_saved_target", text.substring(25).trim())
            normalized.startsWith("open whatsapp chat ") -> AssistantCommand("whatsapp_open_chat", text.substring(19).trim())
            normalized in setOf("read current whatsapp chat", "read whatsapp chat") -> AssistantCommand("whatsapp_read_chat")
            normalized in setOf("suggest whatsapp reply", "suggest a reply for this whatsapp chat") -> AssistantCommand("whatsapp_suggest_reply")
            normalized.startsWith("prepare whatsapp reply ") -> AssistantCommand("whatsapp_prepare_reply", text.substring(23).trim())
            normalized in setOf("confirm whatsapp send", "send prepared whatsapp reply") -> AssistantCommand("whatsapp_confirm_send")
            normalized in setOf("cancel whatsapp send", "discard whatsapp reply") -> AssistantCommand("whatsapp_cancel_send")
            normalized.startsWith("whatsapp to ") -> AssistantCommand("whatsapp_contact_draft", text)
            normalized.startsWith("draft whatsapp message ") -> AssistantCommand("whatsapp_draft", Regex("(?i)^draft whatsapp message\\s+").replace(text, "").trim())
            normalized.startsWith("message on whatsapp ") -> AssistantCommand("whatsapp_draft", Regex("(?i)^message on whatsapp\\s+").replace(text, "").trim())
            isCompoundAppTask(normalized) -> AssistantCommand("phone_task", text)
            normalized.startsWith("open ") -> {
                val target = text.substringAfter(" ", "").trim()
                if (target.startsWith("http://", true) || target.startsWith("https://", true) ||
                    (target.contains(".") && !target.contains(" "))) {
                    AssistantCommand("open_url", target)
                } else AssistantCommand("open_app", target)
            }
            normalized.startsWith("go to ") -> AssistantCommand("open_url", text.substringAfter("go to ").trim())
            normalized.startsWith("visit ") -> AssistantCommand("open_url", text.substringAfter("visit ").trim())
            Regex("^(?:swipe)(?:\\s+screen)?\\s+(left|right|up|down)$", RegexOption.IGNORE_CASE).matches(text) ->
                AssistantCommand("swipe", text.substringAfterLast(" ").lowercase(Locale.ROOT))
            Regex("^scroll\\s+(up|down)(?:\\s+(\\d+)\\s+times?)?$", RegexOption.IGNORE_CASE).matchEntire(text)?.let { match ->
                AssistantCommand("scroll", "${match.groupValues[1].lowercase(Locale.ROOT)}|${match.groupValues[2].ifBlank { "1" }}")
            } != null -> {
                val match = Regex("^scroll\\s+(up|down)(?:\\s+(\\d+)\\s+times?)?$", RegexOption.IGNORE_CASE).matchEntire(text)!!
                AssistantCommand("scroll", "${match.groupValues[1].lowercase(Locale.ROOT)}|${match.groupValues[2].ifBlank { "1" }}")
            }
            Regex("^(?:tap|click)\\s+(?:the\\s+)?(first|second|third|fourth|fifth)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(text) != null -> {
                val match = Regex("^(?:tap|click)\\s+(?:the\\s+)?(first|second|third|fourth|fifth)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(text)!!
                AssistantCommand("tap_ordinal", "${match.groupValues[1].lowercase(Locale.ROOT)}|${match.groupValues[2].trim()}")
            }
            normalized.startsWith("tap ") -> AssistantCommand("tap_text", text.substringAfter("tap ").trim())
            normalized.startsWith("click ") -> AssistantCommand("tap_text", text.substringAfter("click ").trim())
            normalized.startsWith("type ") -> AssistantCommand("type_text", text.substringAfter("type ").trim())
            normalized == "confirm action" || normalized == "yes confirm" -> AssistantCommand("confirm_action")
            normalized == "cancel action" || normalized == "no cancel" -> AssistantCommand("cancel_action")
            normalized == "read screen" || normalized == "what is on my screen" -> AssistantCommand("read_screen")
            normalized in setOf("enable daily greeting", "turn on daily greeting", "enable greeting") -> AssistantCommand("greeting_enable")
            normalized in setOf("disable daily greeting", "turn off daily greeting", "disable greeting") -> AssistantCommand("greeting_disable")
            normalized in setOf("daily greeting status", "is daily greeting enabled") -> AssistantCommand("greeting_status")
            normalized == "confirm plan" || normalized == "start plan" -> AssistantCommand("plan_confirm")
            normalized == "next step" || normalized == "continue plan" -> AssistantCommand("plan_next")
            normalized == "show plan" || normalized == "what is the plan" -> AssistantCommand("plan_show")
            normalized == "cancel plan" -> AssistantCommand("plan_cancel")
            normalized.startsWith("plan with ai ") -> AssistantCommand("plan_ai", Regex("(?i)^plan with ai\\s+").replace(text, "").trim())
            normalized.startsWith("plan ") -> AssistantCommand("plan_create", text.substringAfter("plan ").trim())
            normalized.startsWith("remember ") -> AssistantCommand("remember", text.substringAfter("remember ").trim())
            normalized in setOf("what do you remember", "recall memory", "list memories") -> AssistantCommand("memory_list")
            normalized.startsWith("recall ") -> AssistantCommand("memory_search", text.substringAfter("recall ").trim())
            normalized.startsWith("forget ") -> AssistantCommand("memory_forget", text.substringAfter("forget ").trim())
            normalized == "clear memory" -> AssistantCommand("memory_clear")
            normalized.startsWith("remind me every day to ") -> AssistantCommand("reminder_daily_create", text.substring("remind me every day to ".length).trim())
            normalized.startsWith("remind me every week to ") -> AssistantCommand("reminder_weekly_create", text.substring("remind me every week to ".length).trim())
            normalized.startsWith("snooze reminder ") -> AssistantCommand("reminder_snooze", text.substringAfter("snooze reminder ").trim())
            normalized == "list reminders" || normalized == "show reminders" -> AssistantCommand("reminder_list")
            normalized.startsWith("cancel reminder ") -> AssistantCommand("reminder_cancel", text.substringAfter("cancel reminder ").trim())
            normalized.startsWith("remind me to ") -> AssistantCommand("reminder_create", text.substringAfter("remind me to ").trim())
            normalized in setOf("stop listening", "go offline", "dismiss") -> AssistantCommand("stop")
            else -> AssistantCommand("unknown", text)
        }
    }
    
    /** Split only on an explicit delimiter; commas in natural language are not task boundaries. */
    fun splitParallelTasks(raw: String, maxTasks: Int = 3): List<String> =
        raw.split("||").map { it.trim() }.filter { it.isNotBlank() }.distinct().take(maxTasks.coerceAtLeast(1))
    
    fun parseWhatsAppContactDraft(raw: String): WhatsAppContactDraft? {
        val match = Regex("^whatsapp to\\s+(.+?)\\s+(?:say|saying)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(raw.trim()) ?: return null
        val contact = match.groupValues[1].trim()
        val message = match.groupValues[2].trim()
        return if (contact.isNotBlank() && message.isNotBlank()) WhatsAppContactDraft(contact, message) else null
    }
}
