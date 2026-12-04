package dev.dsh.pocket

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clipToBounds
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

/** One attachment retained on a user message and rendered above its text. */
data class ChatAttachment(val name: String, val mimeType: String, val path: String)

/**
 * One visible row of the transcript. Thinking and tool events stay independent
 * here; the presentation layer groups adjacent steps so long conversations can
 * fold them into one collapsible card without losing their original order.
 */
sealed interface Timeline {
    val seq: Int
    data class Bubble(override val seq: Int, val messageSeq: Int, val messageId: String,
                      val role: String, val text: String,
                      val attachments: List<ChatAttachment> = emptyList()) : Timeline
    data class Thinking(override val seq: Int, val turn: Int, val text: String) : Timeline
    data class Tool(override val seq: Int, val turn: Int, val call: ToolCall) : Timeline
}

data class ToolCall(val seq: Int, val callId: String, val name: String, val arguments: String,
                    val output: String = "", val error: Boolean = false, val exitCode: Int? = null)

/** Bubbles stay separate; every run of adjacent thinking/tool rows becomes one collapsible group. */
sealed interface TimelineGroup {
    val seq: Int
    data class Bubble(val item: Timeline.Bubble) : TimelineGroup {
        override val seq: Int get() = item.seq
    }
    data class Steps(override val seq: Int, val items: List<Timeline>,
                     val failed: Boolean, val exitCodes: List<Int>, val privileged: Boolean) : TimelineGroup
}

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

/** Commands that deliberately elevate privileges are highlighted by the UI. */
internal fun isPrivilegedCommand(command: String): Boolean =
    Regex("(^|[\\s;&|])(su\\s+-c|sudo)([\\s;&|]|$)").containsMatchIn(command)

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

/** Build the transcript in bridge sequence order. */
fun buildTimeline(chat: JSONObject): List<Timeline> {
    data class Entry(val index: Int, val seq: Int, val time: Long, val message: JSONObject?, val event: JSONObject?)
    val entries = ArrayList<Entry>()
    var counter = 0
    chat.objects("messages").forEach { entries.add(Entry(++counter, it.optInt("seq", 0), it.optLong("time"), it, null)) }
    chat.objects("events").forEach { entries.add(Entry(++counter, it.optInt("seq", 0), it.optLong("time"), null, it)) }
    val ordered = if (entries.any { it.seq > 0 }) entries.sortedBy { it.seq } else entries.sortedBy { it.time }

    data class Result(val text: String, val error: Boolean, val exitCode: Int?)
    val results = HashMap<String, Result>()
    for (entry in ordered) {
        val event = entry.event ?: continue
        if (event.string("type") != "tool/result") continue
        val data = event.optJSONObject("data") ?: continue
        val id = data.string("callId")
        if (id.isNotBlank()) {
            val exitCode = if (data.has("exitCode") && !data.isNull("exitCode")) data.optInt("exitCode") else null
            results[id] = Result(data.string("text"), data.optBoolean("error"), exitCode)
        }
    }

    val timeline = ArrayList<Timeline>()
    var row = 0
    for (entry in ordered) {
        val message = entry.message
        if (message != null) {
            val role = message.string("role")
            if (role == "user" || role == "assistant") {
                val attachments = message.optJSONArray("attachments")?.let { array ->
                    (0 until array.length()).mapNotNull { index ->
                        array.optJSONObject(index)?.let {
                            ChatAttachment(it.string("name", tr("附件")), it.string("mimeType"),
                                it.string("path"))
                        }
                    }.filter { it.path.isNotBlank() }
                }.orEmpty()
                timeline.add(Timeline.Bubble(++row, message.optInt("seq", 0), message.string("id"),
                    role, message.string("text"), attachments))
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
                val exitCode = result?.exitCode
                val call = ToolCall(++row, callId, data.string("name", "tool"), data.string("arguments"),
                    output = result?.text.orEmpty(),
                    error = result?.error == true || (exitCode != null && exitCode != 0),
                    exitCode = exitCode)
                timeline.add(Timeline.Tool(row, data.optInt("turn"), call))
            }
        }
    }
    return timeline
}

/**
 * Pure presentation grouping. Adjacent thought/tool rows become one fold;
 * user and assistant bubbles remain boundaries. Failures are sticky for the
 * whole group so an expanded card advertises the bad command before it is
 * opened.
 */
fun groupTimeline(items: List<Timeline>): List<TimelineGroup> {
    val groups = ArrayList<TimelineGroup>()
    val steps = ArrayList<Timeline>()
    fun flush() {
        if (steps.isEmpty()) return
        val tools = steps.filterIsInstance<Timeline.Tool>().map { it.call }
        val exitCodes = tools.mapNotNull { it.exitCode }.filter { it != 0 }
        groups.add(TimelineGroup.Steps(steps.first().seq, steps.toList(),
            failed = tools.any { it.error || (it.exitCode != null && it.exitCode != 0) },
            exitCodes = exitCodes.distinct(),
            privileged = tools.any { isPrivilegedCommand(commandOf(it)) }))
        steps.clear()
    }
    for (item in items) {
        when (item) {
            is Timeline.Bubble -> { flush(); groups.add(TimelineGroup.Bubble(item)) }
            is Timeline.Thinking, is Timeline.Tool -> steps.add(item)
        }
    }
    flush()
    return groups
}

@Composable
fun TimelineGroupRow(group: TimelineGroup, running: Boolean, interactionsEnabled: Boolean = true,
                     canRegenerate: Boolean = false,
                     onEdit: (Timeline.Bubble) -> Unit = {}, onRegenerate: (Timeline.Bubble) -> Unit = {},
                     onOpenAttachment: (ChatAttachment) -> Unit = {}) {
    when (group) {
        is TimelineGroup.Bubble -> BubbleRow(group.item, interactionsEnabled,
            canRegenerate = canRegenerate,
            onEdit = { onEdit(group.item) }, onRegenerate = { onRegenerate(group.item) },
            onOpenAttachment = onOpenAttachment)
        is TimelineGroup.Steps -> StepsCard(group, running)
    }
}

@Composable
private fun BubbleRow(item: Timeline.Bubble, interactionsEnabled: Boolean, canRegenerate: Boolean,
                      onEdit: () -> Unit, onRegenerate: () -> Unit,
                      onOpenAttachment: (ChatAttachment) -> Unit) {
    val user = item.role == "user"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        Surface(color = if (user) Color(0xFFE8EFFF) else Color.White, shape = RoundedCornerShape(18.dp),
            border = if (user) null else BorderStroke(1.dp, Color(0xFFE8EDF5)),
            modifier = Modifier.widthIn(max = 740.dp)) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 15.dp)) {
                if (item.attachments.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        item.attachments.forEach { attachment ->
                            AttachmentCard(attachment) { onOpenAttachment(attachment) }
                        }
                    }
                }
                Text(if (user) tr("你") else "DSH", style = MaterialTheme.typography.labelMedium,
                    color = if (user) Accent else Muted, modifier = Modifier.padding(bottom = 6.dp))
                MarkdownText(item.text, style = MaterialTheme.typography.bodyLarge)
                if (interactionsEnabled && (user || canRegenerate)) {
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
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
private fun AttachmentCard(attachment: ChatAttachment, onClick: () -> Unit) {
    val image = attachment.mimeType.startsWith("image/")
    Surface(color = Color(0x14000000), shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Color(0x16000000)), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (image) Icons.Outlined.Image else Icons.Outlined.InsertDriveFile, null,
                tint = Accent, modifier = Modifier.size(18.dp))
            Column(Modifier.padding(start = 8.dp).weight(1f)) {
                Text(attachment.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                Text(if (image) tr("图片 · 点击预览") else tr("文件 · 点击打开"),
                    style = MaterialTheme.typography.labelSmall, color = Muted)
            }
            Icon(Icons.Outlined.ExpandMore, tr("打开附件"), tint = Faint,
                modifier = Modifier.size(17.dp))
        }
    }
}

@Composable
private fun StepsCard(group: TimelineGroup.Steps, running: Boolean) {
    var open by remember(group.seq) { mutableStateOf(false) }
    // Failure is the stronger signal: red wins over the orange privilege hint.
    val background = when {
        group.failed -> Color(0xFFFFF1F2)
        group.privileged -> Color(0xFFFFF7ED)
        else -> Color.White
    }
    val border = when {
        group.failed -> Color(0xFFFECACA)
        group.privileged -> Color(0xFFFED7AA)
        else -> Color(0xFFE5EAF1)
    }
    val notes = buildList {
        if (group.failed) add(if (group.exitCodes.isEmpty()) tr("失败") else tr("退出码 ") + group.exitCodes.joinToString("/"))
        if (group.privileged) add(tr("su/sudo"))
    }
    Surface(color = background, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth().widthIn(max = 740.dp).clipToBounds()) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Build, null, tint = if (group.failed) Color(0xFFDC2626) else Muted,
                    modifier = Modifier.size(18.dp))
                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                    Text(tr("执行步骤 · ") + group.items.size + tr(" 项"),
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    Text(group.items.map {
                        when (it) {
                            is Timeline.Thinking -> tr("思考")
                            is Timeline.Tool -> actionLabel(actionOf(it.call))
                            is Timeline.Bubble -> ""
                        }
                    }.filter { it.isNotBlank() }.distinct().joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall, color = Muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (running) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                if (notes.isNotEmpty()) Text(notes.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (group.failed) Color(0xFFB91C1C) else Color(0xFFB45309),
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp))
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    if (open) tr("收起") else tr("展开"), tint = Faint, modifier = Modifier.size(18.dp))
            }
            if (open) {
                HorizontalDivider(color = if (group.failed) Color(0xFFFECACA) else Color(0xFFEFF2F7))
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.items.forEachIndexed { index, item ->
                        when (item) {
                            is Timeline.Thinking -> ThinkingCard(item, running && index == group.items.lastIndex)
                            is Timeline.Tool -> ToolCard(item, running && index == group.items.lastIndex)
                            is Timeline.Bubble -> Unit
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
    val privileged = isPrivilegedCommand(commandOf(item.call))
    val note = listOfNotNull(
        item.call.exitCode?.let { tr("退出码 ") + it },
        if (privileged) tr("su/sudo") else null,
    ).joinToString(" · ")
    Fold(open = open, onToggle = { open = !open }, icon = actionIcon(action),
        title = actionLabel(action), subtitle = detailOf(item.call), note = note,
        busy = running && item.call.output.isBlank(),
        accent = if (item.call.error || (item.call.exitCode != null && item.call.exitCode != 0)) Color(0xFFDC2626) else Muted) {
        val command = commandOf(item.call).ifBlank { item.call.arguments }
        if (command.isNotBlank()) {
            Text(tr("输入"), style = MaterialTheme.typography.labelSmall, color = Muted)
            CodeBody(command)
        }
        if (item.call.output.isNotBlank()) {
            Text(tr("输出"), style = MaterialTheme.typography.labelSmall, color = Muted,
                modifier = Modifier.padding(top = 8.dp))
            CodeBody(item.call.output, error = item.call.error || (item.call.exitCode != null && item.call.exitCode != 0))
        } else if (running) {
            Text(tr("等待输出…"), style = MaterialTheme.typography.bodySmall, color = Muted)
        }
    }
}

@Composable
private fun CodeBody(text: String, error: Boolean = false) {
    Surface(color = if (error) Color(0xFF2A1215) else Color(0xFF0F172A), shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clipToBounds()) {
        SelectionContainer {
            Text(text, color = if (error) Color(0xFFFECACA) else Color(0xFFE2E8F0),
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(10.dp))
        }
    }
}

/**
 * One card and its body. The body is a real Column child: a Box would stack
 * expanded input/output content on top of itself and hide the command.
 */
@Composable
private fun Fold(open: Boolean, onToggle: () -> Unit, icon: ImageVector, title: String,
                 subtitle: String, note: String, busy: Boolean, accent: Color = Muted,
                 body: @Composable () -> Unit) {
    Surface(color = Color.White, shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color(0xFFE5EAF1)),
        modifier = Modifier.fillMaxWidth().widthIn(max = 740.dp).clipToBounds()) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(18.dp))
                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.labelSmall,
                        color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (busy) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.labelSmall,
                    color = accent, modifier = Modifier.padding(start = 8.dp, end = 8.dp))
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    if (open) tr("收起") else tr("展开"), tint = Faint, modifier = Modifier.size(18.dp))
            }
            if (open) {
                HorizontalDivider(color = Color(0xFFEFF2F7))
                Column(Modifier.fillMaxWidth().padding(14.dp)) { body() }
            }
        }
    }
}
