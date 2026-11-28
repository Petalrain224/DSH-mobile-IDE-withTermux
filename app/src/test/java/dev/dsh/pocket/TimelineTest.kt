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

    private fun result(turn: Int, step: Int, id: String, text: String, error: Boolean = false) =
        event("tool/result", JSONObject().put("turn", turn).put("step", step).put("callId", id)
            .put("text", text).put("error", error))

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
}
