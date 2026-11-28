package dev.dsh.pocket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
)

/**
 * The official plugins that are bundled with the pinned DSH runtime. They are
 * switches rather than an app-store browser: only packages that ship with the
 * engine are exposed, so a switch cannot install arbitrary code.
 */
@Composable
fun FeatureSettingsPane(state: PocketState, model: PocketModel) {
    LaunchedEffect(Unit) { model.loadFeatures() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("官方功能插件"), fontWeight = FontWeight.SemiBold)
        Text(tr("这些插件随 DSH 引擎一起安装。开关保存后，下一条消息会用新配置启动引擎。"),
            style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
        if (state.featuresLoading && state.features.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(tr("正在读取插件列表…"), Modifier.padding(start = 10.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        state.features.forEach { feature ->
            Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFFF8FAFC),
                modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(feature.name, style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium)
                        Text(feature.description, style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF64748B))
                    }
                    if (state.featureSaving == feature.id) {
                        CircularProgressIndicator(Modifier.padding(end = 10.dp).size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Switch(checked = feature.enabled, enabled = state.featureSaving == null,
                            onCheckedChange = { model.setFeature(feature.id, it) })
                    }
                }
            }
        }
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

/**
 * Balance is an account-level DeepSeek endpoint. Custom OpenAI-compatible
 * gateways may serve a model with a DeepSeek name, but their key cannot query
 * this account, so the card only calls the official API.
 */
@Composable
fun ModelBalanceCard(state: PocketState, model: PocketModel) {
    val official = isDeepSeekOfficialEndpoint(state.settings)
    Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFFF8FAFC), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("账户余额"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f))
                if (state.balanceLoading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else if (official && state.settings.apiKey.isNotBlank()) {
                    IconButton(onClick = { model.refreshBalance() }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Refresh, tr("刷新余额"), modifier = Modifier.size(17.dp),
                            tint = Color(0xFF64748B))
                    }
                }
            }
            when {
                !official -> Text(tr("当前模型不是 DeepSeek 官方端点，不查询余额。"),
                    style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                state.settings.apiKey.isBlank() -> Text(tr("保存 DeepSeek API Key 后可查询余额。"),
                    style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                state.balanceError != null -> Text(state.balanceError, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
                state.balance == null -> Text(if (state.balanceLoading) tr("正在查询…") else tr("每分钟自动查询一次；也可手动刷新。"),
                    style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                else -> {
                    val balance = state.balance!!
                    if (!balance.available) Text(tr("DeepSeek 账户当前不可用。"), style = MaterialTheme.typography.bodySmall)
                    if (balance.items.isEmpty()) Text(tr("接口没有返回余额明细。"), style = MaterialTheme.typography.bodySmall)
                    balance.items.forEach { info ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(info.currency, style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B),
                                modifier = Modifier.weight(1f))
                            Text(info.total, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Text(tr("赠送 ") + info.granted + " · " + tr("充值 ") + info.toppedUp,
                            style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                    }
                    Text(tr("更新于 ") + SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(balance.checkedAt)),
                        style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                }
            }
        }
    }
}
