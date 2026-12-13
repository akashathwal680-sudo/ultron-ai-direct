package com.ultron.assistant

import java.util.Locale

sealed interface AssistantCommand {
    data object WakeWord : AssistantCommand
    data object ReadNotifications : AssistantCommand
    data class PlayMedia(val query: String) : AssistantCommand
    data object PauseMedia : AssistantCommand
    data object ResumeMedia : AssistantCommand
    data object StopAssistant : AssistantCommand
    data object BatteryStatus : AssistantCommand
    data object OpenCamera : AssistantCommand
    data class OpenApp(val name: String) : AssistantCommand
    data object OpenSettings : AssistantCommand
    data object ReadDateTime : AssistantCommand
    data class SearchWeb(val query: String) : AssistantCommand
    data class SaveNote(val note: String) : AssistantCommand
    data class SetAlarm(val hour: Int, val minute: Int) : AssistantCommand
    data class CreateReminder(val text: String) : AssistantCommand
    data class Dial(val number: String) : AssistantCommand
    data class DraftMessage(val recipient: String, val message: String, val whatsapp: Boolean) :
        AssistantCommand
    data class Share(val text: String) : AssistantCommand
    data object Unsupported : AssistantCommand
}

object CommandParser {
    private val alarmPattern = Regex("""(?:set|create)\s+(?:an?\s+)?alarm\s+(?:for\s+)?(\d{1,2})(?::(\d{2}))?\b""", RegexOption.IGNORE_CASE)
    private val reminderPattern = Regex("""(?:remind me to|create (?:a )?reminder to)\s+(.+)""", RegexOption.IGNORE_CASE)
    private val notePattern = Regex("""(?:take a note|note|save a note)\s*(?:that\s+|:)?\s*(.+)""", RegexOption.IGNORE_CASE)
    private val searchPattern = Regex("""(?:search (?:the )?web for|google|look up)\s+(.+)""", RegexOption.IGNORE_CASE)
    private val callPattern = Regex("""(?:call|phone|dial)\s+([+()\d][+()\d\s-]*)""", RegexOption.IGNORE_CASE)
    private val messagePattern =
        Regex("""(?:send|text|whatsapp)\s+(?:a\s+)?(?:message\s+)?(?:to\s+)?(.+?)\s+(?:saying|that says|:)\s+(.+)""", RegexOption.IGNORE_CASE)
    private val sharePattern = Regex("""share\s+(.+)""", RegexOption.IGNORE_CASE)

    fun parse(input: String): AssistantCommand {
        var text = input.trim()
        val hasWakeWord = text.startsWith("ultron", ignoreCase = true)
        if (hasWakeWord) {
            text = text.drop("ultron".length).trim().trimStart(',', ':').trim()
        }
        if (hasWakeWord && text.trimEnd('.', '!', '?', ',').isBlank()) return AssistantCommand.WakeWord
        if (text.isBlank()) return AssistantCommand.Unsupported
        val normalized = text.lowercase(Locale.ROOT)

        if (normalized in setOf("stop", "ultron stop", "assistant stop", "band karo", "ruk jao")) {
            return AssistantCommand.StopAssistant
        }
        if (normalized.contains("notification") ||
            normalized.contains("new message") ||
            normalized.contains("क्या कोई message") ||
            normalized.contains("kya koi message") ||
            normalized.contains("mere paas") ||
            normalized.contains("aaj kya msg aya") ||
            normalized.contains("latest message")) {
            return AssistantCommand.ReadNotifications
        }
        if (normalized.matches(Regex("""(?:battery|battery status|battery kitni|charge kitni)"""))) {
            return AssistantCommand.BatteryStatus
        }
        if (normalized in setOf("open camera", "camera kholo", "take photo", "photo lo")) {
            return AssistantCommand.OpenCamera
        }
        if (normalized.matches(Regex("""(?:pause|stop music|stop the music|music pause|gana band karo)"""))) {
            return AssistantCommand.PauseMedia
        }
        if (normalized.matches(Regex("""(?:resume|play music|music resume|gana chalu karo|gana chalao)"""))) {
            return AssistantCommand.ResumeMedia
        }
        val playQuery = Regex("""(?:play|bajao|chalao)\s+(.+?)(?:\s+(?:on|pe)\s+(?:spotify|youtube music|music))?$""", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.groupValues?.get(1)?.trim()
        if (playQuery != null) return AssistantCommand.PlayMedia(playQuery)

        if (normalized in setOf("open settings", "settings", "phone settings", "open phone settings")) {
            return AssistantCommand.OpenSettings
        }
        if (normalized in setOf("what time is it", "current time", "what is the date", "what's the date", "date and time")) {
            return AssistantCommand.ReadDateTime
        }
        if (normalized.startsWith("open ")) {
            val name = text.removePrefix("open ").trim()
            if (name.equals("settings", true) || name.equals("phone settings", true)) return AssistantCommand.OpenSettings
            if (name.isNotBlank()) return AssistantCommand.OpenApp(name)
        }
        searchPattern.matchEntire(text)?.let { return AssistantCommand.SearchWeb(it.groupValues[1].trim()) }
        notePattern.matchEntire(text)?.let { return AssistantCommand.SaveNote(it.groupValues[1].trim()) }
        reminderPattern.matchEntire(text)?.let { return AssistantCommand.CreateReminder(it.groupValues[1].trim()) }
        alarmPattern.find(text)?.let { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return AssistantCommand.Unsupported
            val minute = match.groupValues[2].takeIf(String::isNotBlank)?.toIntOrNull() ?: 0
            if (hour in 0..23 && minute in 0..59) return AssistantCommand.SetAlarm(hour, minute)
        }
        callPattern.matchEntire(text)?.let {
            return AssistantCommand.Dial(it.groupValues[1].replace(Regex("""[^\d+]"""), ""))
        }
        messagePattern.matchEntire(text)?.let {
            val whatsapp = text.startsWith("whatsapp", ignoreCase = true)
            return AssistantCommand.DraftMessage(it.groupValues[1].trim(), it.groupValues[2].trim(), whatsapp)
        }
        sharePattern.matchEntire(text)?.let { return AssistantCommand.Share(it.groupValues[1].trim()) }
        return AssistantCommand.Unsupported
    }
}
