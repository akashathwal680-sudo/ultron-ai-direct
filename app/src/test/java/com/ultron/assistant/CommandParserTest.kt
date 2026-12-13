package com.ultron.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class CommandParserTest {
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
