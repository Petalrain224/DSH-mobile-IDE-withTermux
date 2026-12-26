package dev.dsh.pocket

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Close
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val model: PocketModel by viewModels()
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        TermuxConnection.allowed.value = granted
        if (!granted) model.error(tr("请在系统设置 → DSH Pocket → 权限中允许在 Termux 运行命令"))
    }
    override fun onResume() {
        super.onResume()
        TermuxConnection.refreshPermission(this)
        TermuxConnection.refreshOverlay(this)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Align Java's default locale with this app's effective one: the system
        // language, or the per-app language chosen in Android settings. Lang.tr()
        // reads Locale.getDefault(), so this is what makes the switch follow.
        Locale.setDefault(resources.configuration.locales[0])
        AppThemeStore.load(this)
        enableEdgeToEdge()
        val systemDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        applySystemBarAppearance(resolveDarkTheme(AppThemeStore.mode, systemDark))
        setContent {
            val themeMode = AppThemeStore.mode
            val darkTheme = resolveDarkTheme(themeMode, isSystemInDarkTheme())
            SideEffect { applySystemBarAppearance(darkTheme) }
            PocketTheme(darkTheme) {
                PocketApp(model) { permission.launch(TermuxConnection.PERMISSION) }
            }
        }
    }

    private fun resolveDarkTheme(mode: AppThemeMode, systemDark: Boolean): Boolean = when (mode) {
        AppThemeMode.SYSTEM -> systemDark
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    private fun applySystemBarAppearance(dark: Boolean) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PocketApp(model: PocketModel, grant: () -> Unit) {
    val colors = LocalPocketColors.current
    val state by model.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var workspacePicker by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val safe: (() -> Unit) -> Unit = { block -> try { block() } catch (e: Exception) { model.error(e.message ?: tr("操作失败")) } }
    LaunchedEffect(state.error) { state.error?.let { snackbar.showSnackbar(it); model.dismissError() } }
    val addWorkspace = { model.browse(state.health?.string("home").orEmpty(), true); workspacePicker = true }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        val wide = maxWidth >= 840.dp
        val panel: @Composable () -> Unit = {
            Sidebar(state, onSelect = { model.select(it); scope.launch { drawer.close() }; tab = 0 },
                onAdd = addWorkspace, onChat = { model.openChat(it); tab = 0; scope.launch { drawer.close() } },
                onNew = { model.newChat(); tab = 0; scope.launch { drawer.close() } }, onSettings = { tab = 3; scope.launch { drawer.close() } },
                onStarChat = model::starChat, onDeleteChat = model::deleteChat, onRenameChat = model::renameChat,
                onStarWorkspace = model::starWorkspace, onDeleteWorkspace = model::deleteWorkspace)
        }
        val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val content: @Composable () -> Unit = {
            Scaffold(containerColor = colors.background, snackbarHost = { SnackbarHost(snackbar) }, topBar = {
                TopAppBar(title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(state.selected?.name ?: "DSH Pocket", fontWeight = FontWeight.SemiBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text("  " + if (state.connected) tr("● Termux") else tr("○ 等待连接"),
                                style = MaterialTheme.typography.labelSmall, maxLines = 1,
                                color = if (state.connected) colors.success else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (tab == 0 && state.viewer == null) {
                            ChatStats(state.chat)
                        }
                    }
                }, navigationIcon = { if (!wide) IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Outlined.Menu, tr("工作区与会话")) } },
                    actions = {
                        if (state.selected != null) IconButton(onClick = { model.newChat(); tab = 0 }) { Icon(Icons.Outlined.AddComment, tr("新建会话")) }
                        IconButton(onClick = { model.connect(); tab = if (state.connected) tab else 3 }) { Icon(Icons.Outlined.Refresh, tr("连接或刷新")) }
                    }, colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background))
            }, bottomBar = {
                // With the keyboard up the bar sits underneath it; keeping it would
                // reserve a blank band exactly where it used to be.
                if (!imeVisible) NavigationBar(containerColor = colors.surface, tonalElevation = 0.dp) {
                    val tabs = listOf(tr("对话") to Icons.Outlined.ChatBubbleOutline, tr("文件") to Icons.Outlined.FolderOpen, tr("终端") to Icons.Outlined.Terminal, tr("环境") to Icons.Outlined.Tune)
                    tabs.forEachIndexed { index, (label, icon) ->
                        NavigationBarItem(selected = tab == index, onClick = {
                            tab = index
                            if (index == 1) state.selected?.let { model.browse(it.path) }
                            if (index == 2 && state.selected != null && state.terminalId == null) model.terminal()
                        }, icon = { Icon(icon, label) }, label = { Text(label) })
                    }
                }
            }) { padding ->
                // The keyboard is inset here rather than by Scaffold, and the bar above
                // steps aside while it is open; the two together leave no blank band.
                Box(Modifier.padding(padding).fillMaxSize().imePadding()) {
                    when (tab) {
                        0 -> ChatPane(state, model, onSetup = { tab = 3 }, onWorkspace = addWorkspace)
                        1 -> FilesPane(state, model, addWorkspace) { directory, command -> tab = 2; model.openTerminalAt(directory, command) }
                        2 -> if (state.terminalId != null) key(state.terminalId) {
                            TerminalPane(state.terminalId!!, model.api, model::error, { model.closeTerminal() }, Modifier.fillMaxSize())
                        } else EmptyPanel(Icons.Outlined.Terminal, tr("你的完整终端"), tr("进入项目目录，运行熟悉的命令。"), if (state.selected == null) tr("选择工作区") else tr("打开终端")) {
                            if (state.selected == null) addWorkspace() else model.terminal()
                        }
                        3 -> EnvironmentPane(state, model, grant, { block -> safe(block) })
                    }
                }
            }
        }
        if (wide) Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(264.dp).fillMaxHeight()) { panel() }
            VerticalDivider(color = colors.border)
            Box(Modifier.weight(1f).fillMaxHeight()) { content() }
        } else ModalNavigationDrawer(drawerState = drawer, drawerContent = { ModalDrawerSheet { Box(Modifier.width(288.dp)) { panel() } } }) { content() }
    }
    if (workspacePicker) WorkspaceDialog(state, model, { workspacePicker = false }, { workspacePicker = false; safe { TermuxConnection.setupStorage(context) } })
    state.viewer?.let { open ->
        // Full screen: the old dialog capped every file at 520 dp, could not zoom
        // a photo and had nowhere to put an editor toolbar.
        Surface(Modifier.fillMaxSize().statusBarsPadding()) {
            FileViewerScreen(open, model, onClose = model::closeFile, onTerminal = { directory, command ->
                model.closeFile()
                tab = 2
                model.openTerminalAt(directory, command)
            })
        }
    }
}

@Composable
private fun Sidebar(state: PocketState, onSelect: (Workspace) -> Unit, onAdd: () -> Unit, onChat: (String) -> Unit,
                    onNew: () -> Unit, onSettings: () -> Unit, onStarChat: (JSONObject) -> Unit,
                    onDeleteChat: (JSONObject) -> Unit, onRenameChat: (JSONObject, String) -> Unit,
                    onStarWorkspace: (Workspace) -> Unit, onDeleteWorkspace: (Workspace) -> Unit) {
    val colors = LocalPocketColors.current
    var chatMenu by remember { mutableStateOf<JSONObject?>(null) }
    var workspaceMenu by remember { mutableStateOf<Workspace?>(null) }
    var chatDelete by remember { mutableStateOf<JSONObject?>(null) }
    var chatRename by remember { mutableStateOf<JSONObject?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var workspaceDelete by remember { mutableStateOf<Workspace?>(null) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 12.dp)) {
            Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(12.dp)) { Icon(Icons.Outlined.Terminal, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.padding(10.dp)) }
            Column(Modifier.padding(start = 12.dp)) {
                Text("DSH Pocket", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(tr("你的移动开发空间"), color = colors.textSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.height(22.dp))
        Button(onClick = onNew, enabled = state.connected && state.selected != null, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
            Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text(tr("新建对话"))
        }
        Row(Modifier.fillMaxWidth().padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("工作区"), style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
            IconButton(onClick = onAdd, enabled = state.connected) { Icon(Icons.Outlined.CreateNewFolder, tr("添加工作区"), modifier = Modifier.size(20.dp)) }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(state.workspaces, key = { it.id }) { workspace ->
                Surface(color = if (state.selected?.id == workspace.id) colors.surface else Color.Transparent, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().clickable { onSelect(workspace) }) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (workspace.starred) Icons.Outlined.Star else Icons.Outlined.Folder, null,
                            tint = if (workspace.starred) colors.star else if (workspace.available) MaterialTheme.colorScheme.primary else colors.textFaint, modifier = Modifier.size(20.dp))
                        Column(Modifier.padding(start = 10.dp).weight(1f)) {
                            Text(workspace.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text(workspace.path, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = { workspaceMenu = workspace }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.MoreVert, tr("工作区操作"), modifier = Modifier.size(17.dp), tint = colors.textFaint)
                        }
                    }
                }
            }
            item { Text(tr("最近对话"), color = colors.textSecondary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp)) }
            items(state.chats, key = { it.string("id") }) { chat ->
                val starred = chat.optBoolean("starred", false)
                val active = state.chat?.string("id") == chat.string("id")
                Surface(color = if (active) colors.primaryContainer else Color.Transparent,
                    shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().clickable { onChat(chat.getString("id")) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(3.dp).height(30.dp).background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                            RoundedCornerShape(2.dp)))
                        Icon(if (starred) Icons.Outlined.Star else Icons.Outlined.ChatBubbleOutline, null,
                            modifier = Modifier.padding(start = 8.dp).size(16.dp),
                            tint = if (starred) colors.star else if (active) MaterialTheme.colorScheme.primary else colors.textSecondary)
                        Column(Modifier.padding(start = 10.dp).weight(1f)) {
                            Text(chat.string("title"), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                color = if (active) colors.onPrimaryContainer else Color.Unspecified)
                            val status = chat.string("status")
                            if (status == "running" || status == "error") Text(
                                if (status == "running") tr("运行中") else tr("出错"), style = MaterialTheme.typography.labelSmall,
                                color = if (status == "running") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        }
                        IconButton(onClick = { chatMenu = chat }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.MoreVert, tr("对话操作"), modifier = Modifier.size(16.dp), tint = colors.textFaint)
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = colors.divider)
        TextButton(onClick = onSettings, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Outlined.Tune, null); Spacer(Modifier.width(8.dp)); Text(tr("连接与模型设置")) }
        Text(BuildConfig.VERSION_NAME + " · " + tr("开发预览"), style = MaterialTheme.typography.labelSmall, color = colors.textFaint, modifier = Modifier.padding(12.dp))
    }
    chatMenu?.let { chat ->
        DropdownMenu(expanded = true, onDismissRequest = { chatMenu = null }) {
            DropdownMenuItem(text = { Text(if (chat.optBoolean("starred", false)) tr("取消星标") else tr("星标置顶")) },
                leadingIcon = { Icon(if (chat.optBoolean("starred", false)) Icons.Outlined.Star else Icons.Outlined.StarBorder, null) },
                onClick = { chatMenu = null; onStarChat(chat) })
            DropdownMenuItem(text = { Text(tr("重命名对话")) }, leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                onClick = { chatMenu = null; renameValue = chat.string("title"); chatRename = chat })
            DropdownMenuItem(text = { Text(tr("删除对话")) }, leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                onClick = { chatMenu = null; chatDelete = chat })
        }
    }
    workspaceMenu?.let { workspace ->
        DropdownMenu(expanded = true, onDismissRequest = { workspaceMenu = null }) {
            DropdownMenuItem(text = { Text(if (workspace.starred) tr("取消星标") else tr("星标置顶")) },
                leadingIcon = { Icon(if (workspace.starred) Icons.Outlined.Star else Icons.Outlined.StarBorder, null) },
                onClick = { workspaceMenu = null; onStarWorkspace(workspace) })
            DropdownMenuItem(text = { Text(tr("从列表移除")) },
                leadingIcon = { Icon(Icons.Outlined.FolderOff, null) },
                onClick = { workspaceMenu = null; workspaceDelete = workspace })
        }
    }
    chatRename?.let { chat -> AlertDialog(onDismissRequest = { chatRename = null },
        title = { Text(tr("重命名对话")) },
        text = { OutlinedTextField(renameValue, { renameValue = it }, singleLine = true,
            label = { Text(tr("对话名称")) }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(enabled = renameValue.isNotBlank(), onClick = {
            val value = renameValue.trim()
            chatRename = null
            onRenameChat(chat, value)
        }) { Text(tr("保存")) } },
        dismissButton = { TextButton(onClick = { chatRename = null }) { Text(tr("取消")) } }) }
    chatDelete?.let { chat -> AlertDialog(onDismissRequest = { chatDelete = null },
        title = { Text(tr("删除这个对话？")) },
        text = { Text(tr("这条对话的消息和工具记录会一并删除，项目文件不受影响。")) },
        confirmButton = { TextButton(onClick = { chatDelete = null; onDeleteChat(chat) }) { Text(tr("删除"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { chatDelete = null }) { Text(tr("取消")) } }) }
    workspaceDelete?.let { workspace -> AlertDialog(onDismissRequest = { workspaceDelete = null },
        title = { Text(tr("从列表移除工作区？")) },
        text = { Text(workspace.path + "\n\n" + tr("只会移除这条记录，磁盘上的项目文件不会被删除。")) },
        confirmButton = { TextButton(onClick = { workspaceDelete = null; onDeleteWorkspace(workspace) }) { Text(tr("移除"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { workspaceDelete = null }) { Text(tr("取消")) } }) }
}

@Composable
private fun ChatPane(state: PocketState, model: PocketModel, onSetup: () -> Unit, onWorkspace: () -> Unit) {
    val colors = LocalPocketColors.current
    if (!state.connected) { EmptyPanel(Icons.Outlined.Hub, tr("把开发环境带在身边"), tr("连接本机 Termux，在真实项目中对话、修改文件和运行命令。"), tr("配置本地环境"), onSetup); return }
    if (state.selected == null) { EmptyPanel(Icons.Outlined.FolderOpen, tr("从一个文件夹开始"), tr("选择已有项目，或创建一个新的目录。文件保留在原位置。"), tr("选择工作区"), onWorkspace); return }
    if (state.chat == null) { EmptyPanel(Icons.Outlined.AutoAwesome, tr("今天想做些什么？"), state.selected.path, tr("在此项目新建对话")) { model.newChat() }; return }
    val chat = state.chat
    val messages = chat.objects("messages")
    val status = chat.string("status")
    val running = status == "running"
    var input by rememberSaveable(chat.string("id")) { mutableStateOf("") }
    val timeline = remember(chat) { buildTimeline(chat) }
    val groups = remember(timeline) { groupTimeline(timeline) }
    val lastUser = timeline.lastOrNull { it is Timeline.Bubble && it.role == "user" }?.seq ?: 0
    val lastAssistantIndex = groups.indexOfLast { it is TimelineGroup.Bubble && it.item.role == "assistant" }
    val chatId = chat.string("id")
    var editing by remember(chatId) { mutableStateOf<Timeline.Bubble?>(null) }
    var editText by remember(chatId) { mutableStateOf("") }
    var editAttachments by remember(chatId) { mutableStateOf<List<Attachment>>(emptyList()) }
    var editAttaching by remember(chatId) { mutableStateOf(false) }
    var versionBubble by remember(chatId) { mutableStateOf<Timeline.Bubble?>(null) }
    var historyOpen by remember(chatId) { mutableStateOf(false) }
    val historyEntries = chat.objects("history")
    val context = LocalContext.current
    val editScope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) model.attachBatch(context, uris)
    }
    val editPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            editAttaching = true
            editScope.launch {
                try { editAttachments = editAttachments + model.prepareEditAttachments(context, uris) }
                catch (e: Exception) { model.error(e.message ?: tr("附件读取失败")) }
                finally { editAttaching = false }
            }
        }
    }
    val listState = rememberLazyListState()
    // Returning to a transcript (a tab switch, a rotation) resumes where it was
    // left; opening a chat for the first time lands on the newest message. This
    // has to be explicit: the list state is recreated with the composition, and
    // it cannot rely on canScrollForward, which is only meaningful after layout.
    LaunchedEffect(chatId) {
        val saved = model.transcriptPosition(chatId)
        if (saved != null) listState.scrollToItem(saved.first, saved.second)
        else if (groups.isNotEmpty()) listState.scrollToItem(groups.lastIndex)
    }
    DisposableEffect(chatId) {
        onDispose {
            model.rememberTranscriptPosition(chatId, listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }
    }
    // Sending always brings the newest message into view, even from further up.
    var seenUser by remember(chatId) { mutableStateOf(lastUser) }
    LaunchedEffect(lastUser) {
        if (lastUser != 0 && lastUser != seenUser) {
            seenUser = lastUser
            if (groups.isNotEmpty()) listState.animateScrollToItem(groups.lastIndex)
        }
    }
    // Otherwise follow only while the reader is already at the bottom, and never
    // on the first composition, which would undo the restore above.
    var followArmed by remember(chatId) { mutableStateOf(false) }
    LaunchedEffect(groups.size) {
        if (!followArmed) { followArmed = true; return@LaunchedEffect }
        if (groups.isNotEmpty() && !listState.canScrollForward) listState.animateScrollToItem(groups.lastIndex)
    }
    // The keyboard takes height away from the transcript, which would leave the newest
    // message below the fold. Opening it means the reader is about to write, so bring
    // the end of the conversation with it.
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(imeVisible) {
        if (imeVisible && groups.isNotEmpty()) listState.animateScrollToItem(groups.lastIndex)
    }
    Column(Modifier.fillMaxSize()) {
        if (historyEntries.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { historyOpen = true }) {
                    Icon(Icons.Outlined.History, null, modifier = Modifier.size(16.dp))
                    Text(tr("修改与回答记录 · ") + historyEntries.size,
                        modifier = Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            if (messages.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Code, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(42.dp))
                    Text(tr("从想法，到运行"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp))
                    Text(tr("描述任务，DSH 会在当前项目里工作。"), color = colors.textSecondary, modifier = Modifier.padding(top = 10.dp))
                }
            }
            itemsIndexed(groups, key = { _, group -> "group-${group.seq}" }) { index, group ->
                TimelineGroupRow(group, running = running && index == groups.lastIndex,
                    interactionsEnabled = !running,
                    canRegenerate = index == lastAssistantIndex && !running,
                    onEdit = { bubble ->
                        editing = bubble; editText = bubble.text
                        editAttachments = bubble.attachments.map { Attachment(it.name, it.mimeType, path = it.path) }
                    },
                    onRegenerate = { model.regenerate() },
                    continuationPending = state.continuationPending,
                    onContinue = { bubble -> model.continueGeneration(bubble.messageId) },
                    onShowVersions = { bubble -> versionBubble = bubble },
                    onOpenAttachment = { attachment -> model.openAttachment(attachment.path, attachment.name) })
            }
            if (running) item { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Text(tr("DSH 正在工作…"), modifier = Modifier.padding(start = 10.dp), color = colors.textSecondary) } }
            if (chat.string("error").isNotBlank()) item { Text(chat.string("error"), color = MaterialTheme.colorScheme.error) }
        }
        // Every chat is continuable, including one restored from a previous run:
        // the engine keeps its sessions under DSH_HOME, so asking again resumes it.
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp).widthIn(max = 1000.dp).fillMaxWidth()) {
            if (state.pendingAttachments.isNotEmpty()) {
                LazyRow(Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.pendingAttachments, key = { it.id }) { file ->
                        InputChip(selected = false,
                            onClick = { if (file.path.isNotBlank()) model.openAttachment(file.path, file.name) },
                            label = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = {
                                Icon(if (file.mimeType.startsWith("image/")) Icons.Outlined.Image
                                    else Icons.Outlined.InsertDriveFile, null, modifier = Modifier.size(16.dp))
                            },
                            trailingIcon = { IconButton(onClick = { model.removeAttachment(file.id) },
                                modifier = Modifier.size(22.dp)) {
                                Icon(Icons.Outlined.Close, tr("移除附件"), Modifier.size(16.dp))
                            } })
                    }
                }
            }
            OutlinedTextField(value = input, onValueChange = { input = it }, placeholder = { Text(tr("描述你想完成的任务…")) }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 6,
                shape = RoundedCornerShape(18.dp),
                leadingIcon = { IconButton(onClick = { picker.launch(arrayOf("*/*")) }) { Icon(Icons.Outlined.AttachFile, tr("添加附件"), tint = colors.textSecondary) } },
                trailingIcon = {
                    if (running) IconButton(onClick = model::stop) { Icon(Icons.Outlined.StopCircle, tr("停止任务"), tint = MaterialTheme.colorScheme.error) }
                    else IconButton(enabled = input.isNotBlank(), onClick = { model.send(input); input = "" }) { Icon(Icons.AutoMirrored.Outlined.Send, tr("发送"), tint = if (input.isNotBlank()) MaterialTheme.colorScheme.primary else colors.textFaint) }
                })
            ChatModelControls(state, model, running)
        }
    }
    editing?.let { bubble ->
        AlertDialog(onDismissRequest = { editing = null },
            title = { Text(tr("修改输入")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(editText, { editText = it }, modifier = Modifier.fillMaxWidth(),
                        minLines = 3, maxLines = 10, label = { Text(tr("消息内容")) })
                    if (editAttachments.isNotEmpty()) {
                        Column(Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            editAttachments.forEach { file ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (file.mimeType.startsWith("image/")) Icons.Outlined.Image
                                        else Icons.Outlined.InsertDriveFile, null, modifier = Modifier.size(16.dp))
                                    Text(file.name, modifier = Modifier.weight(1f).padding(start = 6.dp),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton(onClick = { editAttachments = editAttachments.filterNot { it.id == file.id } },
                                        modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Outlined.Close, tr("移除附件"), modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                    OutlinedButton(enabled = !editAttaching, onClick = { editPicker.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Outlined.AttachFile, null, modifier = Modifier.size(16.dp))
                        Text(if (editAttaching) tr("正在读取附件…") else tr("添加附件"), modifier = Modifier.padding(start = 6.dp))
                    }
                    Text(tr("附件会随本次修改一起保存，旧版本仍可在回答历史中回溯。"),
                        style = MaterialTheme.typography.labelSmall, color = LocalPocketColors.current.textSecondary)
                }
            },
            confirmButton = {
                TextButton(enabled = editText.isNotBlank() && !running && !editAttaching, onClick = {
                    val seq = bubble.messageSeq
                    val nextAttachments = editAttachments
                    editing = null
                    model.editAndResend(seq, editText.trim(), nextAttachments)
                }) { Text(tr("保存并重新发送")) }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(tr("取消")) } })
    }
    versionBubble?.let { bubble -> MessageVersionsDialog(bubble) { versionBubble = null } }
    if (historyOpen) ChatHistoryDialog(historyEntries,
        onRestore = { id -> historyOpen = false; model.restoreHistory(id) },
        onDismiss = { historyOpen = false })
}

@Composable
private fun MessageVersionsDialog(bubble: Timeline.Bubble, onDismiss: () -> Unit) {
    val colors = LocalPocketColors.current
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(tr("回答记录")) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val versions = bubble.versionDetails.ifEmpty {
                    listOf(MessageVersionInfo(bubble.text, bubble.status, bubble.finishReason))
                }
                versions.forEachIndexed { index, version ->
                    Surface(color = colors.surfaceMuted, shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.border)) {
                        Column(Modifier.fillMaxWidth().padding(10.dp)) {
                            Text(tr("版本 ") + (index + 1) + " · " + version.status +
                                if (version.reason.isNotBlank()) " · " + version.reason else "",
                                style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                            SelectionContainer {
                                Text(version.text.ifBlank { tr("（空）") },
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 5.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("关闭")) } })
}

@Composable
private fun ChatHistoryDialog(entries: List<JSONObject>, onRestore: (String) -> Unit, onDismiss: () -> Unit) {
    val colors = LocalPocketColors.current
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(tr("修改与回答记录")) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                entries.asReversed().forEach { entry ->
                    val kind = entry.string("kind")
                    val title = when (kind) {
                        "rewind" -> tr("修改前的记录")
                        "assistant-version" -> tr("中断前的回答")
                        "restore" -> tr("恢复分支前的记录")
                        else -> tr("历史记录")
                    }
                    Surface(color = colors.surfaceMuted, shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.border)) {
                        Column(Modifier.fillMaxWidth().padding(10.dp)) {
                            Text(title, style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium)
                            val previous = entry.optJSONObject("previous")
                            if (previous != null) {
                                Text(previous.string("text").ifBlank { tr("（空）") },
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 5.dp))
                            } else {
                                entry.objects("messages").forEach { message ->
                                    val role = if (message.string("role") == "user") tr("你") else "DSH"
                                    Text(role + "：" + message.string("text").ifBlank { tr("（空）") },
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(top = 5.dp))
                                }
                            }
                            if (kind == "rewind" && entry.string("id").isNotBlank()) {
                                TextButton(onClick = { onRestore(entry.string("id")) }) {
                                    Text(tr("恢复这一分支"))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("关闭")) } })
}

@Composable
private fun EmptyPanel(icon: ImageVector, title: String, subtitle: String, action: String, onClick: () -> Unit) {
    val colors = LocalPocketColors.current
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Surface(color = colors.primaryContainer, shape = RoundedCornerShape(24.dp)) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(24.dp).size(40.dp)) }
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 24.dp))
        Text(subtitle, color = colors.textSecondary, modifier = Modifier.padding(top = 12.dp, bottom = 24.dp), style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onClick, shape = RoundedCornerShape(12.dp)) { Text(action) }
    }
}

@Composable
private fun FilesPane(state: PocketState, model: PocketModel, onWorkspace: () -> Unit,
                      onTerminal: (String, String?) -> Unit) {
    if (state.selected == null) { EmptyPanel(Icons.Outlined.FolderOpen, tr("项目文件"), tr("浏览真实文件，查看代码。"), tr("选择工作区"), onWorkspace); return }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { model.browse(state.browserParent) }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("上一级")) }
            Text(state.browserPath, modifier = Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            IconButton(onClick = { model.browse(state.browserPath) }) { Icon(Icons.Outlined.Refresh, tr("刷新文件")) }
        }
        if (state.browserLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.browserError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(state.entries, key = { index, entry -> "${entry.path}_$index" }) { _, entry ->
                // Runnable files get their own run button, so the file list can
                // start something without opening the viewer first.
                val command = if (entry.directory) null else runCommandFor(entry.path)
                FileRow(entry,
                    onClick = { if (entry.directory) model.browse(entry.path) else model.openFile(entry) },
                    onRun = command?.let { run -> { onTerminal(entry.path.substringBeforeLast('/'), run) } })
            }
        }
    }
}

@Composable
private fun FileRow(entry: FileEntry, onClick: () -> Unit, onRun: (() -> Unit)? = null) {
    val colors = LocalPocketColors.current
    ListItem(headlineContent = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(if (entry.directory) tr("文件夹") else humanSize(entry.size), style = MaterialTheme.typography.labelSmall) },
        leadingContent = { Icon(if (entry.directory) Icons.Outlined.Folder else fileIcon(entry.name), null,
            tint = if (entry.directory) MaterialTheme.colorScheme.primary else colors.textSecondary) },
        trailingContent = onRun?.let { action -> {
            IconButton(onClick = action) { Icon(Icons.Outlined.PlayArrow, tr("在终端运行"), tint = MaterialTheme.colorScheme.primary) }
        } },
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent))
}

@Composable
private fun WorkspaceDialog(state: PocketState, model: PocketModel, dismiss: () -> Unit, grantStorage: () -> Unit) {
    val context = LocalContext.current
    var path by remember(state.browserPath) { mutableStateOf(state.browserPath) }
    var create by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var checkResult by remember(path) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { model.loadShortcuts() }
    DisposableEffect(Unit) { onDispose { model.closeWorkspacePicker() } }
    AlertDialog(onDismissRequest = dismiss, title = { Text(tr("选择工作区目录")) }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            OutlinedTextField(path, { path = it }, label = { Text(tr("目录路径（支持 ~/）")) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("/storage/XXXX-XXXX/projects") },
                trailingIcon = { IconButton(onClick = { model.browse(path.trim(), true) }) { Icon(Icons.Outlined.ArrowForward, tr("打开路径")) } })
            LazyRow {
                items(state.shortcuts, key = { it.path }) { item ->
                    TextButton(onClick = {
                        path = item.path
                        checkResult = item.reason
                        model.browse(item.path, true)
                    }) { Text(if (item.available) item.label else item.label + tr("（不可访问）")) }
                }
            }
            Row {
                TextButton(onClick = { model.loadShortcuts() }, enabled = !state.shortcutsLoading) { Text(tr("刷新存储")) }
                TextButton(enabled = path.isNotBlank() && !checking, onClick = {
                    val target = path.trim()
                    checking = true
                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) { model.api.call("workspace-check", "POST", JSONObject().put("path", target)) }
                            if (path.trim() == target) checkResult = tr("读写验证通过：") + result.getString("path")
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { if (path.trim() == target) checkResult = e.message ?: tr("验证失败") }
                        finally { checking = false }
                    }
                }) { Text(if (checking) tr("验证中…") else tr("验证读写")) }
            }
            if (checkResult.isNotBlank()) Text(checkResult, style = MaterialTheme.typography.bodySmall)
            if (state.shortcutsLoading) Text(tr("正在检查存储权限…"), style = MaterialTheme.typography.bodySmall)
            state.shortcutsError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Text(tr("可选择 SD 卡 / USB 硬盘目录。权限由 Termux 决定；若盘根目录不可写，可尝试 ~/storage/external-1。"), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { runCatching { TermuxConnection.storageSettings(context) }.onFailure { model.error(it.message ?: tr("无法打开权限设置")) } }) {
                Text(tr("外接盘无法写入？打开 Termux 权限设置"))
            }
            Row {
                TextButton(onClick = { model.browse(state.browserParent, true) },
                    enabled = state.browserParent.isNotBlank() && state.browserParent != state.browserPath) { Text(tr("上一级")) }
                TextButton(onClick = grantStorage) { Text(tr("授权 Termux 存储")) }
            }
            if (state.browserLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.browserError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (!state.browserLoading && state.browserError == null && state.entries.isEmpty()) Text(tr("此目录为空或尚未成功打开。"), style = MaterialTheme.typography.bodySmall)
            if (state.browserTruncated) Text(tr("条目过多，仅显示前一部分。"), style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.height(180.dp)) {
                itemsIndexed(state.entries.filter { it.directory }, key = { index, entry -> "${entry.path}_$index" }) { _, entry ->
                    FileRow(entry, onClick = { model.browse(entry.path, true) })
                }
            }
            TextButton(onClick = { create = true }, enabled = path.isNotBlank()) {
                Icon(Icons.Outlined.CreateNewFolder, null); Spacer(Modifier.width(8.dp)); Text(tr("在此新建文件夹"))
            }
        }
    }, confirmButton = { Button(onClick = {
        saving = true
        scope.launch {
            try { model.addWorkspace(path.trim().ifBlank { state.browserPath }, dismiss).join() }
            finally { saving = false }
        }
    }, enabled = !saving && !checking && (path.isNotBlank() || state.browserPath.isNotBlank())) { Text(if (saving) tr("正在验证…") else tr("使用此目录")) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(tr("取消")) } })
    if (create) AlertDialog(onDismissRequest = { create = false }, title = { Text(tr("新建文件夹")) }, text = {
        Column { Text(tr("父目录：$path"), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(tr("文件夹名称")) }) }
    }, confirmButton = { TextButton(onClick = { model.createDirectory(name, path.trim()) { create = false } }, enabled = name.isNotBlank()) { Text(tr("创建")) } },
        dismissButton = { TextButton(onClick = { create = false }) { Text(tr("取消")) } })
}

@Composable
private fun EnvironmentCard(
    title: String,
    icon: ImageVector,
    subtitle: String? = null,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalPocketColors.current
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }
    Surface(shape = RoundedCornerShape(18.dp), color = colors.surface, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold)
                    if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary, modifier = Modifier.padding(top = 2.dp))
                }
                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    if (expanded) tr("收起") else tr("展开"), tint = colors.textFaint)
            }
            if (expanded) {
                HorizontalDivider(color = colors.divider)
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, emphasize: Boolean = false) {
    val colors = LocalPocketColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
            modifier = Modifier.width(92.dp))
        Text(value.ifBlank { "—" }, style = MaterialTheme.typography.bodySmall,
            fontWeight = if (emphasize) FontWeight.Medium else FontWeight.Normal,
            fontFamily = if (emphasize) FontFamily.Monospace else FontFamily.Default,
            modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ConnectionEnvironmentCard(state: PocketState, model: PocketModel, grant: () -> Unit, safe: (() -> Unit) -> Unit) {
    val context = LocalContext.current
    val colors = LocalPocketColors.current
    val result by TermuxConnection.lastResult.collectAsStateWithLifecycle()
    val permitted by TermuxConnection.allowed.collectAsStateWithLifecycle()
    var onboarding by remember { mutableStateOf(false) }
    // Termux owns its prompt, so its switch cannot be typed for the user; this command
    // is the whole of that instruction. It ends with a reload because the property is
    // only read when Termux loads its settings.
    val permissionCommand = TermuxConnection.setupCommand
    LaunchedEffect(Unit) { TermuxConnection.refreshPermission(context) }
    val health = state.health
    EnvironmentCard(
        title = tr("连接与权限"),
        icon = Icons.Outlined.Link,
        subtitle = if (state.connected) {
            tr("Termux 已连接") + " · v" + health?.string("version").orEmpty().ifBlank { "?" } +
                " · " + health?.string("address").orEmpty().ifBlank { "127.0.0.1" }
        } else tr("完成首次连接"),
        initiallyExpanded = !state.connected,
    ) {
        if (!state.connected) {
            // Two permissions gate this, and they are different things: Android must
            // allow this app to run commands in Termux, and Termux must have its own
            // switch on. Showing only one of them is how a first run ended up with
            // nothing left to press.
            Text(tr("首次连接会安装 Node/Python、写入配置并启动本地服务。三步都要做完。"),
                style = MaterialTheme.typography.bodyMedium)
            // The package source decides whether the first download takes minutes or
            // the better part of an hour, and only the user knows where they are. It is
            // written into Termux once, so it is a starting choice, not a setting.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("包源"), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                FilterChip(selected = state.mirror == "global", onClick = { model.setMirror("global") }, label = { Text(tr("全球")) })
                FilterChip(selected = state.mirror == "china", onClick = { model.setMirror("china") }, label = { Text(tr("中国大陆")) })
            }
            Text(tr("决定首次下载几百 MB 的速度；只需选一次，会写入 Termux 的软件源。"),
                style = MaterialTheme.typography.bodySmall)
            // ① Android must allow this app to run commands in Termux.
            if (permitted) {
                Text(tr("✓ ① 已允许本应用在 Termux 中运行命令"), style = MaterialTheme.typography.bodySmall,
                    color = colors.success)
            } else {
                Button(onClick = grant) { Text(tr("① 授予 Termux 权限")) }
                Text(tr("系统会弹出授权框，允许即可。"), style = MaterialTheme.typography.bodySmall)
            }
            // ② Termux's own switch. It cannot be read from here, so a trivial
            // command answers the question instead: Termux refuses it by name.
            var probeTick by remember { mutableStateOf(0) }
            var termuxReady by remember { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(permitted, probeTick) {
                termuxReady = if (!permitted) null
                else runCatching { TermuxConnection.probe(context) }.fold({ true }, { false })
            }
            when (termuxReady) {
                true -> Text(tr("✓ ② Termux 已允许其他应用运行命令"), style = MaterialTheme.typography.bodySmall,
                    color = colors.success)
                else -> {
                    OutlinedButton(onClick = {
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(ClipData.newPlainText(tr("Termux 配置"), permissionCommand))
                        safe { TermuxConnection.openApp(context) }
                    }) { Text(tr("② 允许其他应用在 Termux 中运行命令")) }
                    Text(permissionCommand, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Text(tr("在 Termux 里执行上面这行（已复制），然后回来检查。"),
                        style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { probeTick++ }) { Text(tr("已执行，检查")) }
                        TextButton(onClick = { onboarding = true }) { Text(tr("看说明")) }
                    }
                }
            }
            // ③ Everything is in place: one tap does the rest.
            Button(enabled = permitted && !state.connecting, onClick = { model.connect(firstRun = true) }) {
                Text(tr("③ 一键完成首次连接"))
            }
        }
        if (state.connected && health != null) {
            Surface(shape = RoundedCornerShape(12.dp), color = colors.surfaceMuted,
                modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(tr("本地服务状态"), style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 4.dp))
                    InfoRow(tr("服务版本"), health.string("version"))
                    InfoRow(tr("监听地址"), health.string("address"))
                    InfoRow(tr("进程 PID"), health.optInt("pid", 0).toString())
                    InfoRow(tr("平台 / 架构"), health.string("platform") + " / " + health.string("arch"))
                    InfoRow(tr("Node"), health.string("node"))
                    InfoRow(tr("Python"), if (health.optBoolean("python")) tr("已就绪") else tr("未检测到"))
                    InfoRow(tr("工作区 / 会话"), health.optInt("workspaces").toString() + " / " + health.optInt("sessions"))
                }
            }
        }
        Button(onClick = { model.connect() }, enabled = !state.connecting) {
            if (state.connecting) {
                CircularProgressIndicator(Modifier.size(16.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(if (state.connecting) tr("正在连接…")
                else if (state.connected && state.health?.string("version") != BRIDGE_VERSION) tr("更新本地服务")
                else if (state.connected) tr("刷新状态") else tr("启动本地服务"))
        }
        if (state.connected && state.health?.string("version") != BRIDGE_VERSION) {
            Text(tr("本地服务版本落后，将自动更新。更新会结束终端连接，保留工作区和对话记录。"),
                style = MaterialTheme.typography.bodySmall)
        }
        // Termux names its own requirements precisely. Repeating the one it
        // actually named, with the command attached, is the difference between an
        // error message and a next step.
        if (state.connecting) Text(state.connectionStage + " · " + state.connectionSeconds + tr(" 秒"))
        state.connectionFailure?.let {
            if (!it.contains("allow-external-apps", true) && !it.contains("display over other apps", true) &&
                !it.contains("SYSTEM_ALERT_WINDOW", true)) {
                Text(it, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState()))
            }
        }
        if (state.connectionLog.isNotBlank()) {
            val logScroll = rememberScrollState()
            LaunchedEffect(state.connectionLog, logScroll.maxValue) { logScroll.scrollTo(logScroll.maxValue) }
            Text(tr("运行环境安装日志（自动刷新）"), fontWeight = FontWeight.SemiBold)
            Text(state.connectionLog, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 180.dp).verticalScroll(logScroll))
        }
        if (!state.connected) {
            TextButton(onClick = { safe { TermuxConnection.openApp(context) } }) { Text(tr("打开 Termux 查看")) }
        }
        val connectionError = state.connectionFailure.orEmpty()
        if (connectionError.contains("allow-external-apps", ignoreCase = true)) {
            Text(tr("Termux 拒绝了命令：它内部的 allow-external-apps 开关没有打开。"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Text(permissionCommand, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText(tr("Termux 配置"), permissionCommand))
                safe { TermuxConnection.openApp(context) }
            }) { Text(tr("复制命令并打开 Termux")) }
        }
        // Termux refuses background sessions without its own overlay permission,
        // and that refusal is what a first run sees as "nothing happened".
        val overlay by TermuxConnection.overlay.collectAsStateWithLifecycle()
        LaunchedEffect(result) { TermuxConnection.refreshOverlay(context) }
        if (!overlay || connectionError.contains("display over other apps", true) ||
            connectionError.contains("SYSTEM_ALERT_WINDOW", true)) {
            Text(tr("Termux 在后台打开终端窗口时需要「显示在其他应用上层」权限。"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { safe { TermuxConnection.overlaySettings(context) } }) {
                Text(tr("打开 Termux 权限设置"))
            }
        }
        var details by remember { mutableStateOf(false) }
        TextButton(onClick = { details = !details }) { Text(tr("运行详情")) }
        if (details && result.isNotBlank()) {
            Text(result, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()))
        }
    }
    if (onboarding) {
        AlertDialog(onDismissRequest = { onboarding = false },
            title = { Text(tr("首次连接")) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("Termux 默认不允许其他应用运行命令，需要打开一次这个开关："))
                Text(permissionCommand, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                Text(tr("把上面这行在 Termux 里执行一次，然后回到这里按「已设置，开始连接」——安装 Node/Python、写入配置、启动服务都会自动完成。"))
            } },
            confirmButton = { TextButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText(tr("Termux 配置"), permissionCommand))
                safe { TermuxConnection.openApp(context) }
            }) { Text(tr("复制命令并打开 Termux")) } },
            dismissButton = { TextButton(enabled = permitted && !state.connecting, onClick = {
                onboarding = false
                model.connect(firstRun = true)
            }) { Text(tr("已设置，开始连接")) } })
    }
}

@Composable
private fun DshEngineEnvironmentCard(state: PocketState, model: PocketModel, safe: (() -> Unit) -> Unit) {
    val context = LocalContext.current
    val colors = LocalPocketColors.current
    val health = state.health
    val engine = health?.optJSONObject("engine")
    val dsh = health?.string("dsh").orEmpty()
    val profile = health?.string("dshProfile").orEmpty()
        .ifBlank { engine?.string("profile").orEmpty() }
    val runningSessions = engine?.optInt("runningSessions", 0) ?: 0
    val liveProcesses = engine?.optInt("liveProcesses", 0) ?: 0
    val sessions = engine?.optInt("sessions", 0) ?: 0
    EnvironmentCard(
        title = tr("DSH 引擎"),
        icon = Icons.Outlined.Build,
        subtitle = when {
            dsh.isBlank() -> tr("尚未检测到引擎")
            profile == "sdk" -> tr("SDK 完整模式") + " · " + tr("运行中 ") + runningSessions
            else -> tr("SDK 极简模式") + " · " + tr("运行中 ") + runningSessions
        },
    ) {
        var maintenance by remember { mutableStateOf(false) }
        if (dsh.isBlank()) {
            Button(onClick = { model.installEngine() }, enabled = state.connected && !state.engineRunning) {
                Text(if (state.engineRunning) tr("正在安装…") else tr("安装引擎"))
            }
            // The installer runs inside Termux, so its own log is streamed back
            // here and followed: stage, clock, and the tail scrolling itself.
            if (state.engineStage.isNotBlank()) {
                val progress = listOf(state.engineStage,
                    state.engineSize.takeIf { it.isNotBlank() }?.let { tr("已下载 ") + it },
                    state.engineSeconds.toString() + tr(" 秒")).filterNotNull().joinToString(" · ")
                Text(progress, style = MaterialTheme.typography.bodySmall)
            }
            if (state.engineLog.isNotBlank()) {
                val logScroll = rememberScrollState()
                LaunchedEffect(state.engineLog, logScroll.maxValue) { logScroll.scrollTo(logScroll.maxValue) }
                Surface(shape = RoundedCornerShape(10.dp), color = colors.codeBackground, modifier = Modifier.fillMaxWidth()) {
                    Text(state.engineLog, fontFamily = FontFamily.Monospace, color = colors.codeText,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.heightIn(max = 200.dp).verticalScroll(logScroll).padding(10.dp))
                }
            }
        } else {
            Surface(shape = RoundedCornerShape(12.dp), color = colors.surfaceMuted,
                modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(tr("引擎状态"), style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 4.dp))
                    InfoRow(tr("安装路径"), dsh, emphasize = true)
                    InfoRow(tr("当前 Profile"), profile.ifBlank { "sdk-minimal" })
                    InfoRow(tr("运行中会话"), runningSessions.toString())
                    InfoRow(tr("活跃引擎进程"), liveProcesses.toString())
                    InfoRow(tr("保存的会话"), sessions.toString())
                    InfoRow(tr("平台 / 架构"), health?.string("platform").orEmpty() + " / " + health?.string("arch").orEmpty())
                    InfoRow(tr("Node"), health?.string("node").orEmpty())
                    InfoRow(tr("Python"), if (health?.optBoolean("python") == true) tr("已就绪") else tr("未检测到"))
                }
            }
            Text(tr("SDK 运行模式"), fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = profile == "sdk-minimal",
                    enabled = state.connected && !state.engineSwitching && runningSessions == 0,
                    onClick = { model.setEngineMode("sdk-minimal") },
                    label = { Text(tr("极简 sdk-minimal")) })
                FilterChip(selected = profile == "sdk",
                    enabled = state.connected && !state.engineSwitching && runningSessions == 0,
                    onClick = { model.setEngineMode("sdk") },
                    label = { Text(tr("完整 sdk")) })
            }
            Text(if (runningSessions > 0) tr("有会话正在运行，停止后才能切换模式。")
                else tr("模式是引擎启动参数；切换后会重启空闲引擎，聊天记录和工作区不会丢失。"),
                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            if (state.engineSwitching) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(tr("正在切换并重启空闲引擎…"), modifier = Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            TextButton(onClick = { maintenance = !maintenance }) { Text(tr("维护选项")) }
            if (maintenance) {
                OutlinedButton(onClick = { model.installEngine() }, enabled = state.connected && !state.engineRunning) {
                    Text(tr("更新引擎"))
                }
                TextButton(onClick = {
                    safe { TermuxConnection.openTerminal(context, state.selected?.path ?: TermuxConnection.HOME) }
                }) { Text(tr("打开原生 Termux 终端")) }
            }
        }
    }
}

@Composable
private fun AppSettingsEnvironmentCard(state: PocketState) {
    val context = LocalContext.current
    val colors = LocalPocketColors.current
    val health = state.health
    val themeMode = AppThemeStore.mode
    EnvironmentCard(
        title = tr("应用设置与关于"),
        icon = Icons.Outlined.Settings,
        subtitle = tr("外观、版本与本地服务信息"),
    ) {
        Text(tr("外观模式"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppThemeMode.values().forEach { mode ->
                val label = when (mode) {
                    AppThemeMode.SYSTEM -> tr("跟随系统")
                    AppThemeMode.LIGHT -> tr("浅色")
                    AppThemeMode.DARK -> tr("深色")
                }
                FilterChip(
                    selected = themeMode == mode,
                    onClick = { AppThemeStore.set(context, mode) },
                    label = { Text(label) },
                )
            }
        }
        Text(tr("切换后立即生效，并在下次启动时保留；跟随系统会随设备外观自动切换。"),
            style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        HorizontalDivider(color = colors.divider)
        Text(tr("应用与本地服务"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        InfoRow(tr("应用版本"), BuildConfig.VERSION_NAME)
        InfoRow(tr("版本代码"), BuildConfig.VERSION_CODE.toString())
        InfoRow(tr("应用包名"), BuildConfig.APPLICATION_ID)
        InfoRow(tr("本地服务版本"), health?.string("version").orEmpty())
        InfoRow(tr("本地服务地址"), health?.string("address").orEmpty().ifBlank { "127.0.0.1" })
        Text(tr("主题偏好仅保存在本机；对话与项目文件由本机 Termux 服务管理。"),
            style = MaterialTheme.typography.bodySmall, color = colors.textFaint)
    }
}

@Composable
private fun EnvironmentPane(state: PocketState, model: PocketModel, grant: () -> Unit, safe: (() -> Unit) -> Unit) {
    val colors = LocalPocketColors.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(tr("本地环境"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(tr("DSH 和命令运行在手机上的完整 Termux 中。下面的卡片可折叠。"), color = colors.textSecondary)
        ConnectionEnvironmentCard(state, model, grant, safe)
        DshEngineEnvironmentCard(state, model, safe)
        EnvironmentCard(
            title = tr("模型、API 与余额"),
            icon = Icons.Outlined.Insights,
            subtitle = tr("选择模型、配置供应商，并查看 DeepSeek 官方账户余额"),
        ) {
            ApiPresetsPane(state, model)
        }
        EnvironmentCard(
            title = tr("Agent 与插件设置"),
            icon = Icons.Outlined.Extension,
            subtitle = tr("配置 Agent 行为预设，查看并安装当前 Profile 的插件"),
        ) {
            AgentAndPluginSettingsPane(state, model)
        }
        EnvironmentCard(
            title = tr("手机控制"),
            icon = Icons.Outlined.PhoneAndroid,
            subtitle = tr("无障碍与 Shizuku 相关选项"),
        ) {
            PhoneControlPane()
        }
        AppSettingsEnvironmentCard(state)
        Text(tr("DSH Pocket · 独立开发项目，与 DeepSeek 官方应用无隶属关系。"),
            style = MaterialTheme.typography.labelSmall, color = colors.textFaint)
    }
}
