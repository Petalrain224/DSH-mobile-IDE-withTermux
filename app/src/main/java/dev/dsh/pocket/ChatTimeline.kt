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

/** One attachment retained on a user message and rendered above its text. */
data class ChatAttachment(val name: String, val mimeType: String, val path: String)

/** One retained answer snapshot: current/interrupted/max-tokens/continued. */
data class MessageVersionInfo(val text: String, val status: String = "complete",
                              val finishReason: String = "", val reason: String = "")

/**
 * One visible row of the transcript. Thinking and tool events stay independent
 * here; the presentation layer groups adjacent steps so long conversations can
 * fold them into one collapsible card without losing their original order.
 */
sealed interface Timeline {
    val seq: Int
    data class Bubble(override val seq: Int, val messageSeq: Int, val messageId: String,
                      val role: String, val text: String,
                      val attachments: List<ChatAttachment> = emptyList(),
                      val status: String = "complete", val finishReason: String = "",
                      val versions: List<String> = emptyList(),
                      val versionDetails: List<MessageVersionInfo> = emptyList()) : Timeline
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
                val versionDetails = message.optJSONArray("versions")?.let { array ->
                    (0 until array.length()).mapNotNull { index ->
                        array.optJSONObject(index)?.let {
                            MessageVersionInfo(it.string("text"), it.string("status", "complete"),
                                it.string("finishReason"), it.string("reason"))
                        }
                    }
                }.orEmpty()
                val versions = versionDetails.map { it.text }
                timeline.add(Timeline.Bubble(++row, message.optInt("seq", 0), message.string("id"),
                    role, message.string("text"), attachments, message.string("status", "complete"),
                    message.string("finishReason"), versions, versionDetails))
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
                     canRegenerate: Boolean = false, continuationPending: Set<String> = emptySet(),
                     onEdit: (Timeline.Bubble) -> Unit = {}, onRegenerate: (Timeline.Bubble) -> Unit = {},
                     onContinue: (Timeline.Bubble) -> Unit = {}, onShowVersions: (Timeline.Bubble) -> Unit = {},
                     onOpenAttachment: (ChatAttachment) -> Unit = {}) {
    when (group) {
        is TimelineGroup.Bubble -> BubbleRow(group.item, interactionsEnabled,
            canRegenerate = canRegenerate,
            onEdit = { onEdit(group.item) }, onRegenerate = { onRegenerate(group.item) },
            onContinue = { onContinue(group.item) }, onShowVersions = { onShowVersions(group.item) },
            continuationPending = continuationPending, onOpenAttachment = onOpenAttachment)
        is TimelineGroup.Steps -> StepsCard(group, running)
    }
}

@Composable
private fun BubbleRow(item: Timeline.Bubble, interactionsEnabled: Boolean, canRegenerate: Boolean,
                      onEdit: () -> Unit, onRegenerate: () -> Unit, onContinue: () -> Unit,
                      onShowVersions: () -> Unit, continuationPending: Set<String>,
                      onOpenAttachment: (ChatAttachment) -> Unit) {
    val user = item.role == "user"
    val colors = LocalPocketColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        Surface(color = if (user) colors.userBubble else colors.assistantBubble, shape = RoundedCornerShape(18.dp),
            border = if (user) null else BorderStroke(1.dp, colors.assistantBorder),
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
                    color = if (user) colors.primary else colors.textSecondary,
                    modifier = Modifier.padding(bottom = 6.dp))
                MarkdownText(item.text, style = MaterialTheme.typography.bodyLarge)
                if (!user && item.versions.size > 1) Text(tr("回答记录 · ") + item.versions.size +
                    tr(" 个版本 · 点击查看"), style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(top = 6.dp).clickable(onClick = onShowVersions))
                if (!user && item.status != "complete" && !interactionsEnabled) Text(
                    tr("输出中断 · ") + (item.finishReason.ifBlank { item.status }),
                    style = MaterialTheme.typography.labelSmall, color = colors.warning,
                    modifier = Modifier.padding(top = 6.dp))
                if (interactionsEnabled && (!user && item.status != "complete" && item.text.isNotBlank() ||
                        user || canRegenerate)) {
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
                        if (!user && item.status != "complete" && item.text.isNotBlank()) TextButton(
                            enabled = item.messageId !in continuationPending,
                            onClick = onContinue,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Icon(Icons.Outlined.PlayArrow, null, modifier = Modifier.size(15.dp))
                            Text(tr("继续生成"), style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(start = 4.dp))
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
    val colors = LocalPocketColors.current
    Surface(color = colors.attachmentBg, shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, colors.attachmentBorder), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (image) Icons.Outlined.Image else Icons.Outlined.InsertDriveFile, null,
                tint = colors.primary, modifier = Modifier.size(18.dp))
            Column(Modifier.padding(start = 8.dp).weight(1f)) {
                Text(attachment.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                Text(if (image) tr("图片 · 点击预览") else tr("文件 · 点击打开"),
                    style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            }
            Icon(Icons.Outlined.ExpandMore, tr("打开附件"), tint = colors.textFaint,
                modifier = Modifier.size(17.dp))
        }
    }
}

@Composable
private fun StepsCard(group: TimelineGroup.Steps, running: Boolean) {
    var open by remember(group.seq) { mutableStateOf(false) }
    val colors = LocalPocketColors.current
    // The group card stays neutral. Status colours belong to the individual step
    // cards inside it, so one su/sudo or failed command does not tint the whole run.
    val notes = buildList {
        if (group.failed) add(if (group.exitCodes.isEmpty()) tr("失败") else tr("退出码 ") + group.exitCodes.joinToString("/"))
        if (group.privileged) add(tr("su/sudo"))
    }
    Surface(color = colors.surface, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.fillMaxWidth().widthIn(max = 740.dp).clipToBounds()) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Build, null, tint = colors.textSecondary,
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
                        style = MaterialTheme.typography.labelSmall, color = colors.textSecondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (running) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                if (notes.isNotEmpty()) Text(notes.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp))
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    if (open) tr("收起") else tr("展开"), tint = colors.textFaint, modifier = Modifier.size(18.dp))
            }
            if (open) {
                HorizontalDivider(color = colors.divider)
                Column(Modifier.fillMaxWidth().heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        MarkdownText(item.text,
            style = MaterialTheme.typography.bodySmall.copy(color = LocalPocketColors.current.textSecondary))
    }
}

@Composable
private fun ToolCard(item: Timeline.Tool, running: Boolean) {
    var open by remember(item.seq) { mutableStateOf(false) }
    val action = actionOf(item.call)
    val privileged = isPrivilegedCommand(commandOf(item.call))
    val failed = item.call.error || (item.call.exitCode != null && item.call.exitCode != 0)
    val tone = when {
        failed -> FoldTone.DANGER
        privileged -> FoldTone.WARNING
        else -> FoldTone.NEUTRAL
    }
    val note = listOfNotNull(
        item.call.exitCode?.let { tr("退出码 ") + it },
        if (privileged) tr("su/sudo") else null,
    ).joinToString(" · ")
    Fold(open = open, onToggle = { open = !open }, icon = actionIcon(action),
        title = actionLabel(action), subtitle = detailOf(item.call), note = note,
        busy = running && item.call.output.isBlank(), tone = tone) {
        val colors = LocalPocketColors.current
        val command = commandOf(item.call).ifBlank { item.call.arguments }
        if (command.isNotBlank()) {
            Text(tr("输入"), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            CodeBody(command)
        }
        if (item.call.output.isNotBlank()) {
            Text(tr("输出"), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary,
                modifier = Modifier.padding(top = 8.dp))
            CodeBody(item.call.output, error = failed)
        } else if (running) {
            Text(tr("等待输出…"), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
}

@Composable
private fun CodeBody(text: String, error: Boolean = false) {
    val colors = LocalPocketColors.current
    Surface(color = if (error) colors.codeErrorBackground else colors.codeBackground, shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clipToBounds()) {
        SelectionContainer {
            Text(text, color = if (error) colors.codeErrorText else colors.codeText,
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(10.dp))
        }
    }
}

private enum class FoldTone { NEUTRAL, WARNING, DANGER }

/**
 * One card and its body. The body is a real Column child: a Box would stack
 * expanded input/output content on top of itself and hide the command.
 */
@Composable
private fun Fold(open: Boolean, onToggle: () -> Unit, icon: ImageVector, title: String,
                 subtitle: String, note: String, busy: Boolean, tone: FoldTone = FoldTone.NEUTRAL,
                 accent: Color? = null, body: @Composable () -> Unit) {
    val colors = LocalPocketColors.current
    val background = when (tone) {
        FoldTone.DANGER -> colors.dangerContainer
        FoldTone.WARNING -> colors.warningContainer
        FoldTone.NEUTRAL -> colors.surface
    }
    val border = when (tone) {
        FoldTone.DANGER -> colors.dangerBorder
        FoldTone.WARNING -> colors.warningBorder
        FoldTone.NEUTRAL -> colors.border
    }
    val accentColor = accent ?: when (tone) {
        FoldTone.DANGER -> colors.danger
        FoldTone.WARNING -> colors.warning
        FoldTone.NEUTRAL -> colors.textSecondary
    }
    val dividerColor = when (tone) {
        FoldTone.DANGER -> colors.dangerBorder
        FoldTone.WARNING -> colors.warningBorder
        FoldTone.NEUTRAL -> colors.divider
    }
    Surface(color = background, shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth().widthIn(max = 740.dp).clipToBounds()) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = accentColor, modifier = Modifier.size(18.dp))
                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.labelSmall,
                        color = colors.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (busy) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.labelSmall,
                    color = accentColor, modifier = Modifier.padding(start = 8.dp, end = 8.dp))
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    if (open) tr("收起") else tr("展开"), tint = colors.textFaint, modifier = Modifier.size(18.dp))
            }
            if (open) {
                HorizontalDivider(color = dividerColor)
                // One step must not grow beyond roughly one screen. The inner
                // scroll keeps every line reachable without pushing the whole
                // transcript off-screen.
                Column(Modifier.fillMaxWidth().heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()).padding(14.dp)) { body() }
            }
        }
    }
}
