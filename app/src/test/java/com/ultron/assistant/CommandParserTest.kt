package com.ultron.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class CommandParserTest {
    @Test fun parsesOfflinePhoneAndMediaCommands() {
        assertEquals(AssistantCommand.ReadNotifications, CommandParser.parse("aaj kya msg aya"))
        assertEquals(AssistantCommand.BatteryStatus, CommandParser.parse("battery kitni"))
        assertEquals(AssistantCommand.PlayMedia("gana"), CommandParser.parse("play gana"))
        assertEquals(AssistantCommand.PauseMedia, CommandParser.parse("gana band karo"))
        assertEquals(AssistantCommand.StopAssistant, CommandParser.parse("ruk jao"))
    }

    @Test fun recognizesWakeWordAlone() {
        assertEquals(AssistantCommand.WakeWord, CommandParser.parse("Ultron."))
    }

    @Test fun parsesWakeWordAndSettings() {
        assertEquals(AssistantCommand.OpenSettings, CommandParser.parse("Ultron, open settings"))
    }

    @Test fun parsesAlarmWithDefaultMinutes() {
        assertEquals(AssistantCommand.SetAlarm(7, 0), CommandParser.parse("set an alarm for 7"))
    }

    @Test fun parsesNotesAndReminders() {
        assertEquals(AssistantCommand.SaveNote("buy milk"), CommandParser.parse("note: buy milk"))
        assertEquals(AssistantCommand.CreateReminder("call mom"), CommandParser.parse("remind me to call mom"))
        assertEquals(AssistantCommand.SaveNote("Call Mom"), CommandParser.parse("NOTE: Call Mom"))
    }

    @Test fun leavesUnsupportedCommandsForAiRatherThanClaimingExecution() {
        assertEquals(AssistantCommand.Unsupported, CommandParser.parse("turn on bluetooth"))
        assertEquals(AssistantCommand.Unsupported, CommandParser.parse(""))
    }
}
