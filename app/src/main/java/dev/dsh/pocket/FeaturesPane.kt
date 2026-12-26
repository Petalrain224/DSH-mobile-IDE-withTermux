package dev.dsh.pocket

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One official capability exposed by the bridge's plugin patch. */
data class FeatureItem(
    val id: String,
    val name: String,
    val description: String,
    val enabled: Boolean,
    val scope: String = "session",
    val toggleable: Boolean = true,
    val reason: String = "",
)

/**
 * The official plugins that are bundled with the pinned DSH runtime. They are
 * switches rather than an app-store browser: only packages that ship with the
 * engine are exposed, so a switch cannot install arbitrary code.
 */
@Composable
private fun GlobalPluginSection(state: PocketState) {
    val colors = LocalPocketColors.current
    var expanded by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(14.dp), color = colors.surface, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("全局插件") + " · " + state.plugins.size, fontWeight = FontWeight.Medium)
                    Text(tr("可展开查看当前 Profile 与运行时插件"), style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary)
                }
                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
            }
            if (expanded) {
                HorizontalDivider(color = colors.divider)
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.plugins.forEach { plugin ->
                        Surface(shape = RoundedCornerShape(12.dp), color = colors.surfaceMuted,
                            modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Extension, null,
                                    tint = if (plugin.source == "official") colors.primary else colors.textSecondary,
                                    modifier = Modifier.size(18.dp))
                                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                                    Text(plugin.name, style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(plugin.version + " · " + if (plugin.source == "official") tr("官方") else tr("第三方") +
                                        if (plugin.reason.isNotBlank()) " · " + plugin.reason else "",
                                        style = MaterialTheme.typography.labelSmall, color = colors.textSecondary,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (plugin.description.isNotBlank()) Text(plugin.description,
                                        style = MaterialTheme.typography.labelSmall, color = colors.textFaint,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FeatureSettingsPane(state: PocketState, model: PocketModel) {
    val colors = LocalPocketColors.current
    LaunchedEffect(Unit) { model.loadFeatures() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("官方功能插件"), fontWeight = FontWeight.SemiBold)
        Text(tr("能安全启用的插件可直接开关；其余官方插件仅展示目录。开关保存后，下一条消息会使用新配置启动引擎。"),
            style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        if (state.featuresLoading && state.features.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(tr("正在读取插件列表…"), Modifier.padding(start = 10.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        SessionPluginSection(state, model, limitHeight = true)
        state.featuresError?.let { Text(it, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall) }
        if (!state.featuresLoading) {
            TextButton(onClick = { model.loadFeatures() }) {
                Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(16.dp))
                Text(tr("刷新插件列表"), modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
private fun SessionPluginSection(state: PocketState, model: PocketModel, limitHeight: Boolean) {
    val colors = LocalPocketColors.current
    val items = state.features.filter { it.scope != "global" }
    var expanded by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(14.dp), color = colors.surface,
        modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("会话插件") + " · " + items.size, fontWeight = FontWeight.Medium)
                    Text(tr("可展开查看全部官方会话插件"), style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary)
                }
                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
            }
            if (expanded) {
                HorizontalDivider(color = colors.divider)
                Column(Modifier.fillMaxWidth()
                    .then(if (limitHeight) Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()) else Modifier)
                    .padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.forEach { feature ->
                        Surface(shape = RoundedCornerShape(12.dp), color = colors.surfaceMuted,
                            modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(feature.name, style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = if (feature.toggleable) MaterialTheme.colorScheme.onSurface else colors.textFaint)
                                    Text(if (feature.toggleable) feature.description
                                        else (feature.description + " · " + feature.reason).trim(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary, maxLines = 3,
                                        overflow = TextOverflow.Ellipsis)
                                }
                                // Keep the Switch mounted during a request; a compact
                                // indicator beside it avoids the old spinner/switch flicker.
                                if (feature.toggleable) {
                                    val pending = feature.id in state.featurePending
                                    if (pending) CircularProgressIndicator(
                                        Modifier.padding(end = 6.dp).size(14.dp), strokeWidth = 2.dp)
                                    Switch(checked = feature.enabled, enabled = !pending,
                                        onCheckedChange = { model.setFeature(feature.id, it) })
                                } else {
                                    Text(tr("不可开关"), style = MaterialTheme.typography.labelSmall,
                                        color = colors.textFaint)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
/**
 * Environment card with two clearly separated concerns:
 *
 *  - Agent behaviour presets are prompt-level. The SDK protocol exposes a
 *    system prompt, not the Web UI's official preset registry, so the copy says
 *    exactly that and never claims more compatibility than it has.
 *  - Plugins are profile dependencies installed through the official DSH CLI.
 *    The app previews what is installed and starts installs asynchronously; it
 *    does not try to repair third-party package incompatibilities.
 */
@Composable
fun AgentAndPluginSettingsPane(state: PocketState, model: PocketModel) {
    val colors = LocalPocketColors.current
    LaunchedEffect(state.connected) { if (state.connected) model.loadPlugins() }
    var showCustom by remember { mutableStateOf(false) }
    var customName by remember { mutableStateOf("") }
    var customPrompt by remember { mutableStateOf("") }
    var showInstall by remember { mutableStateOf(false) }
    var installSpec by remember { mutableStateOf("") }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("Agent 设置"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(tr("行为预设是 Prompt 级设置，会随下一条消息注入 DSH。它不是 DSH Web UI 的官方工具组合预设。"),
            style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        state.agentPresets.forEach { preset ->
            val active = preset.id == state.activeAgentPresetId
            Surface(shape = RoundedCornerShape(12.dp),
                color = colors.surfaceMuted, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = active, enabled = false, onClick = {})
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(preset.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(preset.description, style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (!preset.builtIn) {
                        IconButton(onClick = {}, enabled = false) {
                            Icon(Icons.Outlined.Delete, tr("删除自定义预设"),
                                tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        OutlinedButton(onClick = { showCustom = true }, enabled = false) {
            Icon(Icons.Outlined.Add, null, modifier = Modifier.size(17.dp))
            Text(tr("新建自定义预设（即将支持）"), modifier = Modifier.padding(start = 6.dp))
        }

        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 4.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("插件"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(tr("当前 Profile：") + (state.health?.string("dshProfile").orEmpty().ifBlank { "sdk-minimal" }),
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            IconButton(onClick = { model.loadPlugins() }, enabled = state.connected && !state.pluginsLoading) {
                Icon(Icons.Outlined.Refresh, tr("刷新插件"))
            }
        }
        if (state.pluginsLoading && state.plugins.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(tr("正在读取已安装插件…"), Modifier.padding(start = 10.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        state.pluginsError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (!state.pluginsLoading && state.pluginsError == null && state.plugins.isEmpty()) {
            Text(tr("当前 Profile 没有已安装插件，或尚未安装 DSH 引擎。"),
                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        GlobalPluginSection(state)
        Button(onClick = { showInstall = true }, enabled = state.connected && state.pluginJob?.status != "running") {
            Icon(Icons.Outlined.Add, null, modifier = Modifier.size(17.dp))
            Text(tr("安装插件"), modifier = Modifier.padding(start = 6.dp))
        }
        state.pluginJob?.let { job ->
            Surface(shape = RoundedCornerShape(12.dp),
                color = when (job.status) {
                    "failed" -> colors.dangerContainer
                    "succeeded" -> colors.successContainer
                    else -> colors.surfaceMuted
                }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(job.spec, style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text(when (job.status) {
                            "running" -> tr("安装中…")
                            "succeeded" -> tr("已安装")
                            else -> tr("安装失败")
                        }, style = MaterialTheme.typography.labelSmall)
                    }
                    if (job.log.isNotBlank()) Text(job.log,
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()))
                    if (job.error.isNotBlank()) Text(job.error, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    if (job.status != "running") TextButton(onClick = model::clearPluginJob) { Text(tr("关闭")) }
                }
            }
        }
        Text(tr("第三方插件由 DSH 官方插件命令安装；其兼容性与安全性由插件作者负责，本应用暂不为安装产生的兼容性问题兜底。"),
            style = MaterialTheme.typography.labelSmall, color = colors.textFaint)

        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 4.dp))
        FeatureSettingsPane(state, model)
    }

    if (showCustom) {
        AlertDialog(onDismissRequest = { showCustom = false },
            title = { Text(tr("新建 Agent 预设")) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(customName, { customName = it }, singleLine = true,
                    label = { Text(tr("预设名称")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(customPrompt, { customPrompt = it },
                    label = { Text(tr("行为提示词")) }, minLines = 4, maxLines = 10,
                    modifier = Modifier.fillMaxWidth())
                Text(tr("这是 Prompt 级预设，不会改变 DSH 的官方工具组合。"),
                    style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            } },
            confirmButton = { TextButton(enabled = customName.isNotBlank(), onClick = {
                val name = customName.trim()
                val prompt = customPrompt.trim()
                showCustom = false
                model.addCustomAgentPreset(name, prompt)
                customName = ""; customPrompt = ""
            }) { Text(tr("保存")) } },
            dismissButton = { TextButton(onClick = { showCustom = false }) { Text(tr("取消")) } })
    }
    if (showInstall) {
        AlertDialog(onDismissRequest = { showInstall = false },
            title = { Text(tr("安装 DSH 插件")) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(installSpec, { installSpec = it }, singleLine = true,
                    label = { Text(tr("npm 包名或规格")) },
                    placeholder = { Text("@scope/package@version") }, modifier = Modifier.fillMaxWidth())
                Text(tr("插件会安装到当前 DSH Profile，并由官方 CLI 处理。安装期间请勿切换引擎模式。"),
                    style = MaterialTheme.typography.bodySmall)
                Text(tr("第三方插件可能有兼容性、权限或供应链风险，本应用不为安装结果兜底。"),
                    style = MaterialTheme.typography.bodySmall, color = colors.warning)
            } },
            confirmButton = { TextButton(enabled = installSpec.isNotBlank() && state.pluginJob?.status != "running", onClick = {
                val spec = installSpec.trim()
                showInstall = false
                installSpec = ""
                model.installPlugin(spec)
            }) { Text(tr("开始安装")) } },
            dismissButton = { TextButton(onClick = { showInstall = false }) { Text(tr("取消")) } })
    }
}

/**
 * Balance is an account-level DeepSeek endpoint. Custom OpenAI-compatible
 * gateways may serve a model with a DeepSeek name, but their key cannot query
 * this account, so the card only calls the official API.
 */
@Composable
fun ModelBalanceCard(state: PocketState, model: PocketModel) {
    val colors = LocalPocketColors.current
    val official = isDeepSeekOfficialEndpoint(state.settings)
    Surface(shape = RoundedCornerShape(14.dp), color = colors.surfaceMuted, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("账户余额"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f))
                if (state.balanceLoading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else if (official && state.settings.apiKey.isNotBlank()) {
                    IconButton(onClick = { model.refreshBalance() }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Refresh, tr("刷新余额"), modifier = Modifier.size(17.dp),
                            tint = colors.textSecondary)
                    }
                }
            }
            when {
                !official -> Text(tr("当前模型不是 DeepSeek 官方端点，不查询余额。"),
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                state.settings.apiKey.isBlank() -> Text(tr("保存 DeepSeek API Key 后可查询余额。"),
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                state.balanceError != null -> Text(state.balanceError, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
                state.balance == null -> Text(if (state.balanceLoading) tr("正在查询…") else tr("每分钟自动查询一次；也可手动刷新。"),
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                else -> {
                    val balance = state.balance!!
                    if (!balance.available) Text(tr("DeepSeek 账户当前不可用。"), style = MaterialTheme.typography.bodySmall)
                    if (balance.items.isEmpty()) Text(tr("接口没有返回余额明细。"), style = MaterialTheme.typography.bodySmall)
                    balance.items.forEach { info ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(info.currency, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                                modifier = Modifier.weight(1f))
                            Text(info.total, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Text(tr("赠送 ") + info.granted + " · " + tr("充值 ") + info.toppedUp,
                            style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                    }
                    Text(tr("更新于 ") + SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(balance.checkedAt)),
                        style = MaterialTheme.typography.labelSmall, color = colors.textFaint)
                }
            }
        }
    }
}
