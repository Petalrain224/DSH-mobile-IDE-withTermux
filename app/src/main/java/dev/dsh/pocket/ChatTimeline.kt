package dev.dsh.pocket

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject

private val Accent = Color(0xFF2563EB)
private val Muted = Color(0xFF64748B)
private val Faint = Color(0xFF94A3B8)

/**
 * One visible row of the transcript.
 *
 * Thinking and tool events are intentionally independent rows. A turn used to
 * collapse into one card containing every thought and every command, which made
 * a second reasoning block after a command invisible as a new step. The bridge
 * already assigns a monotonic sequence to each event, so preserving that order
 * gives the same "thought, command, thought, file write, answer" rhythm as the
 * official client.
 */
sealed interface Timeline {
    val seq: Int
    data class Bubble(override val seq: Int, val messageSeq: Int, val messageId: String,
                      val role: String, val text: String) : Timeline
    data class Thinking(override val seq: Int, val turn: Int, val text: String) : Timeline
    data class Tool(override val seq: Int, val turn: Int, val call: ToolCall) : Timeline
}

data class ToolCall(val seq: Int, val callId: String, val name: String, val arguments: String,
                    val output: String = "", val error: Boolean = false)

enum class Action { READ, WRITE, RUN, SEARCH, OTHER }

private val READ_COMMANDS = Regex("^(cat|head|tail|less|more|grep|egrep|rg|wc|file|stat|xxd|od|tree|ls|find|diff|du|df|readlink|realpath|which|type|env|printenv)\\b")
private val WRITE_COMMANDS = Regex("^(tee|sed|cp|mv|rm|mkdir|rmdir|touch|chmod|chown|ln|truncate|dd|pip|npm|pnpm|yarn|apt|pkg)\\b")
private val GIT_WRITE = Regex("^git\\s+(apply|add|commit|checkout|restore|reset|clean|clone|pull|init)\\b")
private val GIT_READ = Regex("^git\\s+(diff|status|log|show|branch|remote|blame|ls-files)\\b")

private fun arguments(call: ToolCall): JSONObject? = runCatching { JSONObject(call.arguments) }.getOrNull()

private fun commandOf(call: ToolCall): String {
    val arguments = arguments(call) ?: return ""
    for (key in listOf("command", "cmd", "script")) {
        val value = arguments.optString(key, "")
        if (value.isNotBlank()) return value
    }
    return ""
}

/**
 * Classify a call. Everything the harness runs goes through bash, so the tool
 * name alone says nothing; the command it was given is what tells reading from
 * writing from plain execution.
 */
fun actionOf(call: ToolCall): Action {
    val name = call.name.lowercase()
    if (Regex("read|view|cat|open|fetch").containsMatchIn(name)) return Action.READ
    if (Regex("write|edit|create|save|patch|apply|replace").containsMatchIn(name)) return Action.WRITE
    if (Regex("grep|search|find|glob|ls|list|browse").containsMatchIn(name)) return Action.SEARCH
    val command = commandOf(call).trim()
    if (command.isBlank()) {
        return if (Regex("bash|shell|exec|command|run|terminal|spawn").containsMatchIn(name)) Action.RUN else Action.OTHER
    }
    val head = command.lineSequence().firstOrNull().orEmpty().trim()
    if (READ_COMMANDS.containsMatchIn(head) || GIT_READ.containsMatchIn(head)) return Action.READ
    if (WRITE_COMMANDS.containsMatchIn(head) || GIT_WRITE.containsMatchIn(head)) return Action.WRITE
    if (Regex("(^|[^0-9&])>>?[^&]").containsMatchIn(command)) return Action.WRITE
    return Action.RUN
}

private fun pick(call: ToolCall, vararg keys: String): String {
    val arguments = arguments(call) ?: return ""
    for (key in keys) {
        val value = arguments.optString(key, "")
        if (value.isNotBlank()) return value
    }
    return ""
}

fun actionLabel(action: Action): String = when (action) {
    Action.READ -> tr("读取文件")
    Action.WRITE -> tr("写入文件")
    Action.RUN -> tr("运行命令")
    Action.SEARCH -> tr("联网搜索")
    Action.OTHER -> tr("其它工具")
}

fun actionIcon(action: Action): ImageVector = when (action) {
    Action.READ -> Icons.Outlined.Description
    Action.WRITE -> Icons.Outlined.Edit
    Action.RUN -> Icons.Outlined.PlayArrow
    Action.SEARCH -> Icons.Outlined.Search
    Action.OTHER -> Icons.Outlined.Build
}

/** One line describing a single call. */
fun detailOf(call: ToolCall): String {
    val command = commandOf(call).lineSequence().firstOrNull().orEmpty().trim()
    return when (actionOf(call)) {
        Action.READ -> {
            val path = pick(call, "path", "file_path", "filePath", "file", "target")
            if (path.isNotBlank()) tr("读取 ") + path else command.ifBlank { call.name }
        }
        Action.WRITE -> {
            val path = pick(call, "path", "file_path", "filePath", "file", "target")
            if (path.isNotBlank()) tr("写入 ") + path else command.ifBlank { call.name }
        }
        Action.SEARCH -> {
            val query = pick(call, "query", "pattern", "path", "glob")
            if (query.isNotBlank()) tr("搜索 ") + query else command.ifBlank { call.name }
        }
        else -> command.ifBlank { call.name + "  " + call.arguments.take(90) }
    }
}

/**
 * Build the transcript in bridge sequence order. Tool results are folded into the
 * call that produced them; thoughts stay standalone rows so a later thought can
 * become a new card after any intervening message or tool event.
 */
fun buildTimeline(chat: JSONObject): List<Timeline> {
    data class Entry(val index: Int, val seq: Int, val time: Long, val message: JSONObject?, val event: JSONObject?)
    val entries = ArrayList<Entry>()
    var counter = 0
    chat.objects("messages").forEach { entries.add(Entry(++counter, it.optInt("seq", 0), it.optLong("time"), it, null)) }
    chat.objects("events").forEach { entries.add(Entry(++counter, it.optInt("seq", 0), it.optLong("time"), null, it)) }
    val ordered = if (entries.any { it.seq > 0 }) entries.sortedBy { it.seq } else entries.sortedBy { it.time }

    val results = HashMap<String, Pair<String, Boolean>>()
    for (entry in ordered) {
        val event = entry.event ?: continue
        if (event.string("type") != "tool/result") continue
        val data = event.optJSONObject("data") ?: continue
        val id = data.string("callId")
        if (id.isNotBlank()) results[id] = data.string("text") to data.optBoolean("error")
    }

    val timeline = ArrayList<Timeline>()
    var row = 0
    for (entry in ordered) {
        val message = entry.message
        if (message != null) {
            val role = message.string("role")
            if (role == "user" || role == "assistant") {
                timeline.add(Timeline.Bubble(++row, message.optInt("seq", 0), message.string("id"),
                    role, message.string("text")))
            }
            continue
        }
        val event = entry.event ?: continue
        val data = event.optJSONObject("data") ?: JSONObject()
        when (event.string("type")) {
            "assistant/thinking" -> {
                val text = data.string("text")
                if (text.isNotBlank()) timeline.add(Timeline.Thinking(++row, data.optInt("turn"), text))
            }
            "tool/call" -> {
                val callId = data.string("callId")
                val result = results[callId]
                val call = ToolCall(++row, callId, data.string("name", "tool"), data.string("arguments"),
                    output = result?.first.orEmpty(), error = result?.second == true)
                timeline.add(Timeline.Tool(row, data.optInt("turn"), call))
            }
        }
    }
    return timeline
}

@Composable
fun TimelineRow(item: Timeline, running: Boolean, interactionsEnabled: Boolean = true,
                canRegenerate: Boolean = false,
                onEdit: (Timeline.Bubble) -> Unit = {}, onRegenerate: (Timeline.Bubble) -> Unit = {}) {
    when (item) {
        is Timeline.Bubble -> BubbleRow(item, interactionsEnabled,
            canRegenerate = canRegenerate,
            onEdit = { onEdit(item) }, onRegenerate = { onRegenerate(item) })
        is Timeline.Thinking -> ThinkingCard(item, running)
        is Timeline.Tool -> ToolCard(item, running)
    }
}

@Composable
private fun BubbleRow(item: Timeline.Bubble, interactionsEnabled: Boolean, canRegenerate: Boolean,
                      onEdit: () -> Unit, onRegenerate: () -> Unit) {
    val user = item.role == "user"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        Surface(color = if (user) Color(0xFFE8EFFF) else Color.White, shape = RoundedCornerShape(18.dp),
            modifier = Modifier.widthIn(max = 740.dp)) {
            Column(Modifier.padding(18.dp)) {
                Text(if (user) tr("你") else "DSH", style = MaterialTheme.typography.labelMedium,
                    color = if (user) Accent else Muted, modifier = Modifier.padding(bottom = 8.dp))
                MarkdownText(item.text, style = MaterialTheme.typography.bodyLarge)
                if (interactionsEnabled && (user || canRegenerate)) {
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (user) TextButton(onClick = onEdit, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Icon(Icons.Outlined.Edit, null, modifier = Modifier.size(15.dp))
                            Text(tr("编辑并重新发送"), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 4.dp))
                        }
                        if (canRegenerate) TextButton(onClick = onRegenerate,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(15.dp))
                            Text(tr("重新生成"), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThinkingCard(item: Timeline.Thinking, running: Boolean) {
    var open by remember(item.seq) { mutableStateOf(false) }
    Fold(open = open, onToggle = { open = !open }, icon = Icons.Outlined.Psychology,
        title = tr("思考"), subtitle = item.text.lineSequence().firstOrNull().orEmpty(),
        note = "", busy = running) {
        MarkdownText(item.text, style = MaterialTheme.typography.bodySmall.copy(color = Color(0xFF475569)))
    }
}

@Composable
private fun ToolCard(item: Timeline.Tool, running: Boolean) {
    var open by remember(item.seq) { mutableStateOf(false) }
    val action = actionOf(item.call)
    Fold(open = open, onToggle = { open = !open }, icon = actionIcon(action),
        title = actionLabel(action), subtitle = detailOf(item.call), note = "",
        busy = running && item.call.output.isBlank()) {
        val command = commandOf(item.call).ifBlank { item.call.arguments }
        if (command.isNotBlank()) {
            Text(tr("输入"), style = MaterialTheme.typography.labelSmall, color = Muted)
            CodeBody(command)
        }
        if (item.call.output.isNotBlank()) {
            Text(tr("输出"), style = MaterialTheme.typography.labelSmall, color = Muted,
                modifier = Modifier.padding(top = 8.dp))
            CodeBody(item.call.output, error = item.call.error)
        } else if (running) {
            Text(tr("等待输出…"), style = MaterialTheme.typography.bodySmall, color = Muted)
        }
    }
}

@Composable
private fun CodeBody(text: String, error: Boolean = false) {
    Surface(color = if (error) Color(0xFF2A1215) else Color(0xFF0F172A), shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        SelectionContainer {
            Text(text, color = if (error) Color(0xFFFECACA) else Color(0xFFE2E8F0),
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(10.dp))
        }
    }
}

/**
 * One card and its body. The body is a child of the Surface, not a sibling placed
 * underneath it: the old nested fold drew expanded command output outside the
 * rounded frame. Every tool/thought row uses this same component.
 */
@Composable
private fun Fold(open: Boolean, onToggle: () -> Unit, icon: ImageVector, title: String,
                 subtitle: String, note: String, busy: Boolean, body: @Composable () -> Unit) {
    Surface(color = Color.White, shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color(0xFFE5EAF1)), modifier = Modifier.fillMaxWidth().widthIn(max = 740.dp)) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = Muted, modifier = Modifier.size(18.dp))
                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.labelSmall,
                        color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (busy) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.labelSmall,
                    color = Faint, modifier = Modifier.padding(start = 8.dp, end = 8.dp))
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    if (open) tr("收起") else tr("展开"), tint = Faint, modifier = Modifier.size(18.dp))
            }
            if (open) {
                HorizontalDivider(color = Color(0xFFEFF2F7))
                Box(Modifier.fillMaxWidth().padding(14.dp)) { body() }
            }
        }
    }
}
