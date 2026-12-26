package dev.dsh.pocket

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineTest {
    private fun message(role: String, text: String, id: String = role + "-message") =
        JSONObject().put("role", role).put("text", text).put("id", id).put("time", 1)

    private fun event(type: String, data: JSONObject) =
        JSONObject().put("type", type).put("data", data).put("time", 1)

    // numbered mirrors what the bridge writes; without it, old records have no seq.
    private fun chat(numbered: Boolean, vararg entries: JSONObject): JSONObject {
        val messages = JSONArray()
        val events = JSONArray()
        var seq = 0
        for (entry in entries) {
            val copy = JSONObject(entry.toString())
            if (numbered) copy.put("seq", ++seq)
            if (copy.has("role")) messages.put(copy) else events.put(copy)
        }
        return JSONObject().put("messages", messages).put("events", events)
    }

    private fun call(turn: Int, step: Int, id: String, name: String, command: String) =
        event("tool/call", JSONObject().put("turn", turn).put("step", step).put("callId", id)
            .put("name", name).put("arguments", JSONObject().put("command", command).toString()))

    private fun result(turn: Int, step: Int, id: String, text: String, error: Boolean = false,
                       exitCode: Int? = null) =
        event("tool/result", JSONObject().put("turn", turn).put("step", step).put("callId", id)
            .put("text", text).put("error", error).apply { if (exitCode != null) put("exitCode", exitCode) })

    private fun thinking(turn: Int, step: Int, text: String) =
        event("assistant/thinking", JSONObject().put("turn", turn).put("step", step).put("text", text))

    @Test
    fun aSecondThoughtAfterAToolBecomesANewThinkingRow() {
        val timeline = buildTimeline(chat(true,
            message("user", "do it", "user-1"),
            thinking(1, 1, "Inspect the project"),
            call(1, 2, "a", "bash", "ls -la"),
            result(1, 2, "a", "file.txt"),
            thinking(1, 3, "Now run the program"),
            call(1, 4, "b", "bash", "python3 main.py"),
            message("assistant", "done", "assistant-1"),
        ))

        assertEquals(6, timeline.size)
        assertTrue(timeline[0] is Timeline.Bubble)
        assertEquals("Inspect the project", (timeline[1] as Timeline.Thinking).text)
        val firstTool = timeline[2] as Timeline.Tool
        assertEquals("a", firstTool.call.callId)
        assertEquals("file.txt", firstTool.call.output)
        assertEquals("Now run the program", (timeline[3] as Timeline.Thinking).text)
        assertEquals("b", (timeline[4] as Timeline.Tool).call.callId)
        assertEquals("done", (timeline[5] as Timeline.Bubble).text)
        assertEquals(listOf("Bubble", "Thinking", "Tool", "Thinking", "Tool", "Bubble"),
            timeline.map { it::class.simpleName })
    }

    @Test
    fun everyToolCallIsItsOwnCardAndResultsFoldByCallId() {
        val timeline = buildTimeline(chat(true,
            call(1, 1, "a", "bash", "ls"),
            call(1, 2, "b", "bash", "pwd"),
            result(1, 1, "a", "one"),
            result(1, 2, "b", "two", error = true),
        ))

        val tools = timeline.filterIsInstance<Timeline.Tool>()
        assertEquals(2, tools.size)
        assertEquals("one", tools[0].call.output)
        assertEquals("two", tools[1].call.output)
        assertTrue(tools[1].call.error)
    }

    @Test
    fun inputAndAnswerKeepTheirMessageIdentityForEditingAndRegeneration() {
        val userSeq = 1
        val timeline = buildTimeline(chat(true,
            message("user", "change me", "user-id"),
            thinking(1, 1, "thinking"),
            message("assistant", "answer", "assistant-id"),
        ))

        val user = timeline[0] as Timeline.Bubble
        val answer = timeline.last() as Timeline.Bubble
        assertEquals(userSeq, user.messageSeq)
        assertEquals("user-id", user.messageId)
        assertEquals("assistant-id", answer.messageId)
        assertEquals("answer", answer.text)
    }

    @Test
    fun toolResultsWithoutACallDoNotCreateOrphanRows() {
        val timeline = buildTimeline(chat(true,
            result(1, 1, "orphan", "nobody asked"),
            message("assistant", "answer"),
        ))

        assertEquals(1, timeline.size)
        assertTrue(timeline.single() is Timeline.Bubble)
    }

    @Test
    fun recordsWrittenBeforeNumberingStillGetUniqueRows() {
        val timeline = buildTimeline(chat(false,
            message("user", "hello"),
            thinking(1, 1, "first"),
            call(1, 2, "a", "bash", "ls"),
            thinking(1, 3, "second"),
            message("assistant", "hi"),
        ))

        assertEquals(5, timeline.size)
        assertEquals(5, timeline.map { it.seq }.distinct().size)
    }

    @Test
    fun adjacentThoughtsAndToolsGroupButBubblesBreakTheGroup() {
        val timeline = buildTimeline(chat(true,
            message("user", "go", "u"),
            thinking(1, 1, "plan"),
            call(1, 2, "a", "bash", "ls"),
            result(1, 2, "a", "ok"),
            thinking(1, 3, "next"),
            message("assistant", "done", "a"),
            thinking(2, 1, "again"),
        ))
        val groups = groupTimeline(timeline)
        assertEquals(4, groups.size)
        assertTrue(groups[0] is TimelineGroup.Bubble)
        assertEquals(3, (groups[1] as TimelineGroup.Steps).items.size)
        assertTrue(groups[2] is TimelineGroup.Bubble)
        assertEquals(1, (groups[3] as TimelineGroup.Steps).items.size)
    }

    @Test
    fun exitCodesAndPrivilegeAreSurfacedByTheGroup() {
        val timeline = buildTimeline(chat(true,
            call(1, 1, "a", "bash", "sudo apt update"),
            result(1, 1, "a", "failed", exitCode = 17),
        ))
        val group = groupTimeline(timeline).single() as TimelineGroup.Steps
        assertTrue(group.failed)
        assertTrue(group.privileged)
        assertEquals(listOf(17), group.exitCodes)
        assertEquals(17, (timeline.single() as Timeline.Tool).call.exitCode)
        assertTrue((timeline.single() as Timeline.Tool).call.error)
    }

    @Test
    fun answerStatusAndVersionSnapshotsAreParsedForContinueAndHistory() {
        val versions = JSONArray()
            .put(JSONObject().put("text", "partial").put("status", "max-tokens")
                .put("finishReason", "max-tokens").put("reason", "max-tokens"))
            .put(JSONObject().put("text", "partial continued").put("status", "complete")
                .put("finishReason", "completed").put("reason", "completed"))
        val answer = message("assistant", "partial continued", "assistant-versioned")
            .put("status", "complete").put("finishReason", "completed").put("versions", versions)
        val timeline = buildTimeline(chat(true, answer))
        val bubble = timeline.single() as Timeline.Bubble
        assertEquals("complete", bubble.status)
        assertEquals(2, bubble.versionDetails.size)
        assertEquals("max-tokens", bubble.versionDetails[0].status)
        assertEquals("partial", bubble.versionDetails[0].text)
        assertEquals("completed", bubble.versionDetails[1].finishReason)
    }

    @Test
    fun privilegeDetectionDoesNotMatchSubstrings() {
        assertTrue(isPrivilegedCommand("sudo -n ls"))
        assertTrue(isPrivilegedCommand("echo x; su -c 'id'"))
        assertTrue(!isPrivilegedCommand("echo sudoers"))
        assertTrue(!isPrivilegedCommand("pseudocode"))
    }
}
