package desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Locale
import javax.swing.JFileChooser

// ---- COAST-inspired Theme Palettes ----
private data class ThemePalette(
    val isDark: Boolean,
    val bgCanvas: Color,
    val bgCard: Color,
    val bgTopBar: Color,
    val bgElevated: Color,
    val bgHover: Color,
    val bgInput: Color,
    val borderSubtle: Color,
    val borderStrong: Color,
    val accent: Color,
    val accentBg: Color,
    val accentAmber: Color,
    val accentRed: Color,
    val accentRedBg: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val onAccent: Color
)

private enum class Accent(val dark: Color, val light: Color) {
    Green(Color(0xFF34D399), Color(0xFF006747)),
    Purple(Color(0xFFC4A4FF), Color(0xFF6939B2)),
    Pink(Color(0xFFFF9BC7), Color(0xFFA42564)),
    Blue(Color(0xFF83BCFF), Color(0xFF165AB0)),
    Amber(Color(0xFFFBC663), Color(0xFF8C4A04));

    fun shade(isDark: Boolean) = if (isDark) dark else light
}

private fun darkPalette(accent: Color): ThemePalette {
    val red = Color(0xFFF87171)
    return ThemePalette(
        isDark = true,
        bgCanvas = Color(0xFF141517),
        bgCard = Color(0xFF1C1D20),
        bgTopBar = Color(0xFF202226),
        bgElevated = Color(0xFF27282C),
        bgHover = Color(0xFF2F3136),
        bgInput = Color(0xFF17181B),
        borderSubtle = Color(0xFF2E3035),
        borderStrong = Color(0xFF3A3C42),
        accent = accent,
        accentBg = accent.copy(alpha = 0.14f),
        accentAmber = Color(0xFFFBBF24),
        accentRed = red,
        accentRedBg = red.copy(alpha = 0.14f),
        textPrimary = Color(0xFFF3F4F6),
        textSecondary = Color(0xFFC1C5CF),
        textMuted = Color(0xFFA4A8B2),
        onAccent = Color(0xFF0B1410)
    )
}

private fun lightPalette(accent: Color): ThemePalette {
    val red = Color(0xFFDC2626)
    return ThemePalette(
        isDark = false,
        bgCanvas = Color(0xFFF2F3F6),
        bgCard = Color(0xFFFFFFFF),
        bgTopBar = Color(0xFFF9FAFB),
        bgElevated = Color(0xFFECEEF2),
        bgHover = Color(0xFFE3E6EC),
        bgInput = Color(0xFFF4F5F8),
        borderSubtle = Color(0xFFE1E4EA),
        borderStrong = Color(0xFFCDD2DC),
        accent = accent,
        accentBg = accent.copy(alpha = 0.12f),
        accentAmber = Color(0xFFD97706),
        accentRed = red,
        accentRedBg = red.copy(alpha = 0.12f),
        textPrimary = Color(0xFF111318),
        textSecondary = Color(0xFF4B5563),
        textMuted = Color(0xFF596271),
        onAccent = Color(0xFFFFFFFF)
    )
}

private val TrafficClose = Color(0xFFFF5F57)
private val TrafficMin = Color(0xFFFEBC2E)
private val TrafficMax = Color(0xFF28C840)

// ---- DTOs ----
@Serializable
data class HealthDto(
    val status: String,
    val dbPath: String,
    val embedModel: String,
    val chatModel: String,
    val pending: Int = 0,
    val needsSetup: Boolean = false
)

@Serializable
data class ThreadDto(
    val threadId: String,
    val messageCount: Int,
    val chunkCount: Int,
    val firstTimestampMs: Long,
    val lastTimestampMs: Long
)

@Serializable
data class ImportRequestDto(
    val path: String,
    val windowSize: Int = 3,
    val overlap: Int = 1,
    val forceReindex: Boolean = false,
    val searchOnly: Boolean = false
)

@Serializable
data class ImportResponseDto(
    val totalThreads: Int,
    val totalNewMessages: Int,
    val totalEmbeddings: Int,
    val skippedCount: Int,
    val deferred: Int = 0
)

@Serializable
data class AskRequestDto(
    val question: String,
    val topK: Int = 3,
    val minScore: Double = 0.0,
    val threadId: String? = null,
    val searchOnly: Boolean = false
)

@Serializable
data class SourceDto(
    val threadId: String,
    val startMessageId: Long,
    val endMessageId: Long,
    val chunkText: String,
    val modelName: String,
    val score: Double
)

@Serializable
data class AskResponseDto(
    val question: String,
    val answer: String,
    val sources: List<SourceDto>
)

@Serializable
data class ErrorDto(val error: String)

data class ChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val sources: List<SourceDto> = emptyList()
)

class RagApiClient(private val baseUrl: String = "http://127.0.0.1:8080") {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build()

    fun models(name: String? = null): ModelMenu? {
        val builder = HttpRequest.newBuilder(URI.create("$baseUrl/models")).timeout(Duration.ofSeconds(60))
        if (name != null) builder.header("X-Local-Chat", "desktop")
            .POST(HttpRequest.BodyPublishers.ofString(name))
        val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == 200)
        return if (name == null) json.decodeFromString(ModelMenu.serializer(), response.body()) else null
    }

    fun getHealth(): HealthDto {
        val req = HttpRequest.newBuilder(URI.create("$baseUrl/health")).timeout(Duration.ofSeconds(20)).GET().build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        checkOk(resp)
        return json.decodeFromString(HealthDto.serializer(), resp.body())
    }

    fun getThreads(): List<ThreadDto> {
        val req = HttpRequest.newBuilder(URI.create("$baseUrl/threads")).timeout(Duration.ofSeconds(20)).GET().build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        checkOk(resp)
        return json.decodeFromString(ListSerializer(ThreadDto.serializer()), resp.body())
    }

    fun readProfile(): String {
        val request = HttpRequest.newBuilder(URI.create("$baseUrl/profile"))
            .header("X-Local-Chat", "desktop")
            .timeout(Duration.ofSeconds(10)).GET().build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        checkOk(response)
        return json.decodeFromString<Map<String, String>>(response.body()).getValue("displayName")
    }

    fun saveProfile(displayName: String) {
        val request = HttpRequest.newBuilder(URI.create("$baseUrl/profile"))
            .header("X-Local-Chat", "desktop")
            .header("Content-Type", "text/plain; charset=utf-8")
            .timeout(Duration.ofSeconds(20))
            .POST(HttpRequest.BodyPublishers.ofString(displayName)).build()
        checkOk(client.send(request, HttpResponse.BodyHandlers.ofString()))
    }

    fun finishIndex() {
        val req = HttpRequest.newBuilder(URI.create("$baseUrl/index-pending"))
            .header("X-Local-Chat", "desktop").POST(HttpRequest.BodyPublishers.noBody()).build()
        checkOk(client.send(req, HttpResponse.BodyHandlers.ofString()))
    }

    fun importPath(path: String, searchOnly: Boolean): ImportResponseDto {
        val body = json.encodeToString(ImportRequestDto.serializer(), ImportRequestDto(path = path, searchOnly = searchOnly))
        val req = HttpRequest.newBuilder(URI.create("$baseUrl/import"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        checkOk(resp)
        return json.decodeFromString(ImportResponseDto.serializer(), resp.body())
    }

    fun ask(question: String, threadId: String? = null, topK: Int = 3, searchOnly: Boolean): AskResponseDto {
        val body = json.encodeToString(
            AskRequestDto.serializer(),
            AskRequestDto(question = question, topK = topK, threadId = threadId, searchOnly = searchOnly)
        )
        val req = HttpRequest.newBuilder(URI.create("$baseUrl/ask"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        checkOk(resp)
        return json.decodeFromString(AskResponseDto.serializer(), resp.body())
    }

    private fun checkOk(resp: HttpResponse<String>) {
        if (resp.statusCode() !in 200..299) {
            val msg = runCatching {
                json.decodeFromString(ErrorDto.serializer(), resp.body()).error
            }.getOrElse { resp.body().ifBlank { "HTTP ${resp.statusCode()}" } }
            error(msg)
        }
    }
}

@Composable
fun App(
    isMaximized: Boolean,
    onClose: () -> Unit,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    draggableArea: @Composable (Modifier, @Composable () -> Unit) -> Unit
) {
    val api = remember { RagApiClient() }
    val scope = rememberCoroutineScope()
    val composerFocus = remember { FocusRequester() }

    val prefs = remember { java.util.prefs.Preferences.userRoot().node("local-chat-rag") }
    var isDarkTheme by remember { mutableStateOf(prefs.getBoolean("darkTheme", true)) }
    var choice by remember {
        val saved = prefs.get("accent", Accent.Green.name)
        mutableStateOf(Accent.entries.firstOrNull { it.name == saved } ?: Accent.Green)
    }
    val targetPalette = remember(isDarkTheme, choice) {
        if (isDarkTheme) darkPalette(choice.dark) else lightPalette(choice.light)
    }
    val palette = targetPalette.copy(
        accent = animateColorAsState(targetPalette.accent, tween(160)).value,
        accentBg = animateColorAsState(targetPalette.accentBg, tween(160)).value,
        bgCanvas = animateColorAsState(targetPalette.bgCanvas, tween(170)).value,
        bgTopBar = animateColorAsState(targetPalette.bgTopBar, tween(170)).value,
        bgCard = animateColorAsState(targetPalette.bgCard, tween(170)).value,
        bgInput = animateColorAsState(targetPalette.bgInput, tween(170)).value,
        bgElevated = animateColorAsState(targetPalette.bgElevated, tween(170)).value,
        textPrimary = animateColorAsState(targetPalette.textPrimary, tween(140)).value,
        textSecondary = animateColorAsState(targetPalette.textSecondary, tween(140)).value
    )

    var searchOnly by remember { mutableStateOf(prefs.getBoolean("searchOnly", false)) }
    var pending by remember { mutableStateOf(0) }
    var statusText by remember { mutableStateOf("Connecting…") }
    var isConnected by remember { mutableStateOf(false) }
    var threads by remember { mutableStateOf<List<ThreadDto>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedThreadId by remember { mutableStateOf<String?>(null) }

    var showImportBar by remember { mutableStateOf(false) }
    var importPath by remember { mutableStateOf("") }
    var isImporting by remember { mutableStateOf(false) }
    var importFeedback by remember { mutableStateOf<String?>(null) }

    var question by remember { mutableStateOf("") }
    var isAsking by remember { mutableStateOf(false) }
    var nextId by remember { mutableStateOf(1L) }
    // A null key represents All conversations. These histories never touch Messenger data.
    val histories = remember { mutableStateMapOf<String?, List<ChatMessage>>() }
    val messages = histories[selectedThreadId].orEmpty()
    var askingIn by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    val labels = remember(threads) {
        val names = threads.associate { t ->
            val id = t.threadId
            id to id.substringAfterLast('/').replace(Regex("""_\d+$"""), "")
                .replace('_', ' ').trim().ifBlank { id }
        }
        val counts = names.values.groupingBy { it.lowercase() }.eachCount()
        names.mapValues { (id, label) -> if (counts[label.lowercase()] == 1) label else id }
    }
    val selectedLabel = selectedThreadId?.let { labels[it] ?: it }
    val filteredThreads = remember(threads, searchQuery) {
        if (searchQuery.isBlank()) threads
        else threads.filter {
            it.threadId.contains(searchQuery.trim(), true) || labels.getValue(it.threadId).contains(searchQuery.trim(), true)
        }
    }

    var profileName by remember { mutableStateOf<String?>(null) }
    var profileOpen by remember { mutableStateOf(false) }
    var firstLaunch by remember { mutableStateOf(false) }
    var setupChecked by remember { mutableStateOf(false) }
    var refreshId by remember { mutableStateOf(0L) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshNotice by remember { mutableStateOf("") }
    fun refreshServer(manual: Boolean = false) {
        if (manual && refreshing) return
        val requestId = ++refreshId
        refreshing = true
        refreshNotice = if (manual) "Refreshing local conversations..." else ""
        scope.launch {
            try {
                val (health, threadList, name) = withContext(Dispatchers.IO) {
                    val health = api.getHealth()
                    val threads = api.getThreads()
                    val owner = if (health.needsSetup) "" else runCatching { api.readProfile() }.getOrNull()
                    Triple(health, threads, owner)
                }
                if (requestId != refreshId) return@launch
                profileName = name
                val sorted = threadList.sortedByDescending { it.lastTimestampMs }
                val changed = sorted != threads || health.pending != pending || health.chatModel != statusText
                if (manual) {
                    val result = when {
                        !isConnected -> "Reconnected"
                        changed -> "Updated"
                        else -> "Already up to date"
                    }
                    refreshNotice = "$result  \u00b7  ${sorted.size} chats  \u00b7  ${sorted.sumOf { it.messageCount }} messages"
                }
                isConnected = true
                pending = health.pending
                statusText = health.chatModel
                threads = sorted
                if (!setupChecked) {
                    setupChecked = true
                    firstLaunch = health.needsSetup
                    profileOpen = firstLaunch
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (requestId != refreshId) return@launch
                isConnected = false
                statusText = "Offline"
                refreshNotice = "Refresh failed. Check the local server and retry."
            } finally {
                if (requestId == refreshId) refreshing = false
            }
        }
    }

    fun sendQuestion() {
        val q = question.trim()
        if (q.isEmpty() || !isConnected || isAsking) return
        val origin = selectedThreadId
        val localOnly = searchOnly
        askingIn = origin
        question = ""
        histories[origin] = messages + ChatMessage(id = nextId++, isUser = true, text = q)
        isAsking = true
        scope.launch {
            try {
                val resp = withContext(Dispatchers.IO) {
                    api.ask(question = q, threadId = origin, searchOnly = localOnly)
                }
                histories[origin] = histories[origin].orEmpty() + ChatMessage(
                    id = nextId++,
                    isUser = false,
                    text = resp.answer,
                    sources = resp.sources
                )
            } catch (e: Exception) {
                histories[origin] = histories[origin].orEmpty() + ChatMessage(
                    id = nextId++,
                    isUser = false,
                    text = "Error: ${e.message}"
                )
            } finally {
                isAsking = false
            }
        }
    }

    LaunchedEffect(Unit) { refreshServer() }
    LaunchedEffect(refreshId, refreshing, refreshNotice) {
        if (!refreshing && refreshNotice.isNotEmpty()) {
            delay(if (isConnected) 3000L else 5500L)
            refreshNotice = ""
        }
    }

    val outerShape = if (isMaximized) RoundedCornerShape(0.dp) else RoundedCornerShape(16.dp)
    val outerPadding = if (isMaximized) 0.dp else 4.dp
    val outerBorder = if (isMaximized) 0.dp else 1.dp

    val colorScheme = if (isDarkTheme) {
        darkColorScheme(
            primary = palette.accent,
            background = palette.bgCanvas,
            surface = palette.bgCard,
            onPrimary = palette.onAccent,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            background = palette.bgCanvas,
            surface = palette.bgCard,
            onPrimary = palette.onAccent,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary
        )
    }

    var showModels by remember { mutableStateOf(false) }
    MaterialTheme(colorScheme = colorScheme) {
        if (profileOpen) ProfileDialog(api, palette, firstLaunch, profileName,
            onCancel = { profileOpen = false },
            onSaved = { saved ->
                profileName = saved
                refreshNotice = if (saved.isBlank()) "Setup complete" else "Profile saved"
                if (firstLaunch && threads.isEmpty()) {
                    searchOnly = true
                    prefs.putBoolean("searchOnly", true)
                }
                firstLaunch = false
                profileOpen = false
            })
        if (confirmClear) AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = palette.bgCard,
            title = { Text("Clear this history?", color = palette.textPrimary) },
            text = { Text("Remove the questions and answers in this view? Your imported messages and other views will stay intact.",
                color = palette.textSecondary) },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    histories.remove(selectedThreadId)
                    confirmClear = false
                }) { Text("Clear history", color = palette.accentRed) }
            }
        )
        if (showModels) ModelPicker(api, palette, { showModels = false }) {
            statusText = it
            searchOnly = false
            prefs.putBoolean("searchOnly", false)
            showModels = false
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(outerPadding)
                .then(
                    if (isMaximized) Modifier
                    else Modifier.shadow(18.dp, outerShape, clip = false)
                )
                .clip(outerShape)
                .background(palette.bgCanvas)
                .then(
                    if (isMaximized) Modifier
                    else Modifier.border(outerBorder, palette.borderSubtle, outerShape)
                )
                .padding(12.dp)
        ) {
            val compact = maxWidth < 960.dp
            val showBrand = maxWidth >= 490.dp
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                var sidebar by remember(compact) { mutableStateOf(!compact && prefs.getBoolean("sidebar", true)) }
                var menu by remember(compact) { mutableStateOf(false) }
                val status = when {
                    !isConnected -> statusText
                    searchOnly -> "Local search"
                    pending > 0 -> "$pending pending - open Import"
                    else -> statusText
                }
                fun switchTheme() {
                    isDarkTheme = !isDarkTheme
                    prefs.putBoolean("darkTheme", isDarkTheme)
                }
                fun toggleAI() {
                    if (!isAsking && !isImporting) {
                        searchOnly = !searchOnly
                        prefs.putBoolean("searchOnly", searchOnly)
                    }
                }
                fun toggleImport() {
                    if (compact) sidebar = false
                    showImportBar = !showImportBar
                }
                draggableArea(
                    Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp))
                        .background(palette.bgTopBar)
                        .border(1.dp, palette.borderSubtle, RoundedCornerShape(14.dp))
                        .padding(horizontal = if (compact) 12.dp else 16.dp)
                ) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
                        TrafficLights(onClose, onMinimize, onToggleMaximize)
                        Spacer(Modifier.width(4.dp))
                        if (showBrand) Text("Local Chat", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        if (!compact) Text("RAG", color = palette.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(1.dp).height(20.dp).background(palette.borderStrong))
                        TopPill(if (compact && sidebar) "Back" else "Chats", sidebar, palette) {
                            sidebar = !sidebar
                            if (!compact) prefs.putBoolean("sidebar", sidebar)
                        }
                        if (!compact) {
                            TopPill("Import", showImportBar, palette) { toggleImport() }
                            TopPill("Refresh", refreshing, palette) { refreshServer(manual = true) }
                            TopPill(if (searchOnly) "AI off" else "AI auto", searchOnly, palette) { toggleAI() }
                            TopPill("Models", showModels, palette) { showModels = true }
                        }
                        Spacer(Modifier.weight(1f))
                        if (!compact) {
                            Box(Modifier.size(32.dp).clip(CircleShape).background(palette.bgInput)
                                .border(1.dp, palette.borderStrong, CircleShape)
                                .clickable(enabled = isConnected && !refreshing && !isAsking && !isImporting) { profileOpen = true },
                                contentAlignment = Alignment.Center) {
                                if (profileName.isNullOrBlank()) AppIcon(Mark.Profile, palette.textSecondary, "Profile")
                                else Text(nameInitials(profileName.orEmpty()), color = palette.accent,
                                    fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                    modifier = Modifier.semantics { contentDescription = "Profile" })
                            }
                        }
                        AccentPicker(choice, palette) {
                            choice = it
                            prefs.put("accent", it.name)
                        }
                        ThemeSwitch(isDarkTheme, palette) { switchTheme() }
                        if (compact) {
                            Box {
                                TopPill("Menu", menu, palette) { menu = true }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false },
                                    containerColor = palette.bgCard) {
                                    Text(status, color = if (isConnected) palette.accent else palette.accentRed,
                                        modifier = Modifier.padding(16.dp), fontSize = 12.sp)
                                    DropdownMenuItem(text = { Text(if (showImportBar) "Close import" else "Import") },
                                        onClick = { menu = false; toggleImport() })
                                    DropdownMenuItem(text = { Text("Profile") },
                                        enabled = isConnected && !refreshing && !isAsking && !isImporting,
                                        onClick = { menu = false; profileOpen = true })
                                    DropdownMenuItem(text = { Text("Refresh local chats") }, enabled = !refreshing,
                                        onClick = { menu = false; refreshServer(manual = true) })
                                    DropdownMenuItem(text = { Text(if (searchOnly) "Enable AI auto" else "Turn AI off") },
                                        enabled = !isAsking && !isImporting, onClick = { menu = false; toggleAI() })
                                    DropdownMenuItem(text = { Text("Models") },
                                        onClick = { menu = false; showModels = true })
                                }
                            }
                        } else {
                            Text(status, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (isConnected) palette.accent else palette.accentRed,
                                fontSize = 12.sp, fontWeight = FontWeight.Medium,
                                modifier = Modifier.widthIn(max = 196.dp).clip(RoundedCornerShape(20.dp))
                                    .background(if (isConnected) palette.accentBg else palette.accentRedBg)
                                    .clickable { if (pending > 0) showImportBar = true else showModels = true }
                                    .padding(horizontal = 12.dp, vertical = 6.dp))
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = refreshNotice.isNotEmpty(),
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    enter = fadeIn(tween(120)), exit = fadeOut(tween(120))
                ) {
                    val tint = if (refreshing || isConnected) palette.accent else palette.accentRed
                    Row(Modifier.shadow(6.dp, RoundedCornerShape(12.dp))
                        .background(palette.bgElevated).border(1.dp, palette.borderStrong, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (refreshing) CircularProgressIndicator(Modifier.size(16.dp), color = tint, strokeWidth = 2.dp)
                        else AppIcon(if (isConnected) Mark.Check else Mark.Close, tint, edge = 16.dp)
                        Text(refreshNotice, color = palette.textPrimary, fontSize = 13.sp)
                    }
                }

                // ===== Two-Card Split Workspace =====
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AnimatedVisibility(
                        visible = sidebar,
                        enter = expandHorizontally(tween(if (compact) 0 else 190), expandFrom = Alignment.Start) + fadeIn(tween(140)),
                        exit = shrinkHorizontally(tween(if (compact) 0 else 170), shrinkTowards = Alignment.Start) +
                            fadeOut(tween(if (compact) 0 else 100))
                    ) {
                        Column(
                            modifier = Modifier
                                .then(if (compact) Modifier.fillMaxWidth() else Modifier.width(276.dp))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.bgCard)
                                .border(1.dp, palette.borderSubtle, RoundedCornerShape(14.dp))
                                .padding(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "CONVERSATIONS",
                                    color = palette.textMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp
                                )
                                Text(
                                    text = "${threads.size}",
                                    color = palette.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Spacer(Modifier.height(10.dp))

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(palette.bgInput)
                                    .border(1.dp, palette.borderSubtle, RoundedCornerShape(9.dp))
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (searchQuery.isEmpty()) {
                                    Text("Filter threads…", color = palette.textMuted, fontSize = 13.sp)
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    singleLine = true,
                                    textStyle = TextStyle(color = palette.textPrimary, fontSize = 13.sp),
                                    cursorBrush = SolidColor(palette.accent),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            Spacer(Modifier.height(10.dp))

                            CoastThreadRow(
                                title = "All conversations",
                                all = true,
                                subtitle = "${threads.sumOf { it.messageCount }} messages",
                                badge = "${threads.size}",
                                selected = selectedThreadId == null,
                                palette = palette,
                                onClick = { selectedThreadId = null; if (compact) sidebar = false }
                            )

                            Spacer(Modifier.height(8.dp))
                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(palette.borderSubtle))
                            Spacer(Modifier.height(8.dp))

                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(filteredThreads, key = { it.threadId }) { thread ->
                                    CoastThreadRow(
                                        title = labels.getValue(thread.threadId),
                                        subtitle = java.time.Instant.ofEpochMilli(thread.lastTimestampMs).atZone(java.time.ZoneId.systemDefault())
                                            .format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy")),
                                        badge = "${thread.messageCount}",
                                        selected = selectedThreadId == thread.threadId,
                                        palette = palette,
                                        onClick = { selectedThreadId = thread.threadId; if (compact) sidebar = false }
                                    )
                                }
                            }
                        }
                    }
                    if (!compact || !sidebar) Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.bgCard)
                            .border(1.dp, palette.borderSubtle, RoundedCornerShape(14.dp))
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = selectedLabel ?: "All conversations",
                                    color = palette.textPrimary,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (selectedThreadId == null)
                                        "Searching ${threads.sumOf { it.messageCount }.countLabel("message")} across ${threads.size.countLabel("chat")}"
                                    else "Scoped to selected thread only",
                                    color = palette.textSecondary,
                                    fontSize = 12.sp
                                )
                            }

                            if (messages.isNotEmpty()) {
                                HeaderAction("Clear history", palette, icon = Mark.Clear, iconOnly = compact,
                                    enabled = !isAsking || askingIn != selectedThreadId) { confirmClear = true }
                            }
                            if (selectedThreadId != null) {
                                if (messages.isNotEmpty()) Spacer(Modifier.width(8.dp))
                                HeaderAction("Clear filter", palette) { selectedThreadId = null }
                            }
                        }

                        AnimatedVisibility(
                            visible = showImportBar,
                            enter = expandVertically(tween(180)) + fadeIn(tween(140)),
                            exit = shrinkVertically(tween(150)) + fadeOut(tween(120))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.bgInput)
                                    .border(1.dp, palette.borderSubtle, RoundedCornerShape(10.dp))
                                    .padding(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(palette.bgCard)
                                            .border(1.dp, palette.borderStrong, RoundedCornerShape(8.dp))
                                            .padding(horizontal = 10.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        if (importPath.isEmpty()) {
                                            Text("Choose an export...", maxLines = 1, overflow = TextOverflow.Ellipsis, color = palette.textMuted, fontSize = 13.sp)
                                        }
                                        BasicTextField(
                                            value = importPath,
                                            onValueChange = { importPath = it },
                                            singleLine = true,
                                            textStyle = TextStyle(color = palette.textPrimary, fontSize = 13.sp),
                                            cursorBrush = SolidColor(palette.accent),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    OutlinedButton(
                                        enabled = !isImporting,
                                        onClick = { pickImportTarget(selectDirectory = false)?.let { importPath = it } },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        border = BorderStroke(1.dp, palette.borderStrong)
                                    ) {
                                        Text("File", color = palette.textPrimary, fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        enabled = !isImporting,
                                        onClick = { pickImportTarget(selectDirectory = true)?.let { importPath = it } },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        border = BorderStroke(1.dp, palette.borderStrong)
                                    ) {
                                        Text("Folder", color = palette.textPrimary, fontSize = 12.sp)
                                    }
                                    Button(
                                        enabled = isConnected && !isImporting && importPath.isNotBlank(),
                                        onClick = {
                                            val target = importPath.trim()
                                            isImporting = true
                                            importFeedback = "Indexing…"
                                            scope.launch {
                                                try {
                                                    val res = withContext(Dispatchers.IO) { api.importPath(target, searchOnly) }
                                                    if (importPath.trim() == target) importPath = ""
                                                    val saved = when (res.totalNewMessages) {
                                                        0 -> "No new messages."
                                                        1 -> "Saved 1 new message."
                                                        else -> "Saved ${res.totalNewMessages} new messages."
                                                    }
                                                    importFeedback = if (res.deferred > 0)
                                                        "$saved You can search now. AI indexing is pending for ${res.deferred.countLabel("chat")}."
                                                    else "$saved Checked ${res.totalThreads.countLabel("chat")}. Skipped ${res.skippedCount}."
                                                    refreshServer()
                                                } catch (e: Exception) {
                                                    importFeedback = "Error: ${e.message}"
                                                } finally {
                                                    isImporting = false
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.accent,
                                            contentColor = palette.onAccent
                                        )
                                    ) {
                                        Text(if (isImporting) "Indexing…" else "Import", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                if (pending > 0) {
                                    TextButton(enabled = !searchOnly && !isImporting && !isAsking,
                                        onClick = {
                                            isImporting = true
                                            importFeedback = "Building AI index..."
                                            scope.launch {
                                                try {
                                                    withContext(Dispatchers.IO) { api.finishIndex() }
                                                    importFeedback = "AI index updated."
                                                } catch (e: Exception) {
                                                    importFeedback = e.message
                                                } finally {
                                                    isImporting = false
                                                    refreshServer()
                                                }
                                            }
                                        }) {
                                        Text(if (searchOnly) "Switch to AI auto to index ${pending.countLabel("chat")}"
                                            else "Finish AI indexing (${pending.countLabel("chat")})")
                                    }
                                }
                                importFeedback?.let {
                                    Spacer(Modifier.height(6.dp))
                                    Text(it, color = palette.textSecondary, fontSize = 12.sp)
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(palette.borderSubtle))

                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            if (messages.isEmpty()) {
                                QuickQuestions(palette, selectedLabel, searchOnly, threads.isEmpty(),
                                    onImport = { showImportBar = true },
                                    onChoose = { question = it; composerFocus.requestFocus() })
                            } else key(selectedThreadId) {
                                val listState = rememberLazyListState()
                                val processing = isAsking && askingIn == selectedThreadId
                                LaunchedEffect(messages.size, processing) {
                                    listState.animateScrollToItem(if (processing) messages.size else messages.lastIndex)
                                }
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 900.dp).fillMaxSize(),
                                    contentPadding = PaddingValues(vertical = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    items(messages, key = { it.id }) { msg ->
                                        CoastChatBubble(msg, palette)
                                    }
                                    if (processing) item(key = "processing") {
                                        Row(verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            CircularProgressIndicator(Modifier.size(16.dp),
                                                color = palette.accent, strokeWidth = 2.dp)
                                            Text(if (searchOnly) "Searching messages..." else "Preparing answer...",
                                                fontSize = 13.sp, color = palette.textSecondary)
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.bgInput)
                                .border(1.dp, palette.borderStrong, RoundedCornerShape(12.dp))
                                .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (question.isEmpty()) {
                                    Text(
                                        text = if (searchOnly) "Search messages or ask for counts and dates..."
                                        else if (selectedThreadId == null) "Ask across all chats…"
                                        else "Ask about $selectedLabel...",
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        color = palette.textMuted,
                                        fontSize = 13.sp
                                    )
                                }
                                BasicTextField(
                                    value = question,
                                    onValueChange = { question = it },
                                    singleLine = true,
                                    textStyle = TextStyle(color = palette.textPrimary, fontSize = 13.sp),
                                    cursorBrush = SolidColor(palette.accent),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(composerFocus)
                                        .onPreviewKeyEvent { ev ->
                                            if (ev.key == Key.Enter && ev.type == KeyEventType.KeyDown) {
                                                sendQuestion()
                                                true
                                            } else false
                                        }
                                )
                            }

                            val canSend = isConnected && !isAsking && question.isNotBlank()
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (canSend) palette.accent else palette.bgElevated)
                                    .clickable(enabled = canSend) { sendQuestion() },
                                contentAlignment = Alignment.Center
                            ) {
                                if (isAsking) CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.accent
                                ) else AppIcon(Mark.Send,
                                    if (canSend) palette.onAccent else palette.textMuted, "Send question")
                            }
                        }
                    }
                }
            }

        }
    }
}

@Composable
private fun ProfileDialog(api: RagApiClient, palette: ThemePalette, first: Boolean,
                          current: String?, onCancel: () -> Unit, onSaved: (String) -> Unit) {
    var name by remember(current) { mutableStateOf(current.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun save(value: String) {
        saving = true
        failed = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) { api.saveProfile(value) }
                onSaved(value)
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!saving) onCancel() },
        containerColor = palette.bgCard,
        icon = {
            if (current.isNullOrBlank()) AppIcon(if (first) Mark.Chats else Mark.Profile, palette.accent, edge = 30.dp)
            else Box(Modifier.size(52.dp).background(palette.accentBg, CircleShape),
                contentAlignment = Alignment.Center) {
                Text(nameInitials(current), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = palette.accent)
            }
        },
        title = { Text(if (first) "Welcome to Local Chat RAG" else "Messenger profile",
            color = palette.textPrimary, fontSize = 21.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (first) Text("Import a Messenger JSON export to search your chats on this computer. You can use search without Ollama.",
                    color = palette.textPrimary)
                if (current == null) Text("Could not load your profile. Close this window and use Refresh to try again.",
                    color = palette.accentRed)
                else if (current.isNotBlank()) Text("Current name: $current", color = palette.textPrimary,
                    fontWeight = FontWeight.SemiBold)
                Text("Use the exact name from your export so the app can identify messages you sent.",
                    color = palette.textSecondary)
                OutlinedTextField(value = name, onValueChange = { value ->
                    if (value.length <= 200 && value.none { it.isISOControl() }) name = value
                }, singleLine = true, enabled = current != null && !saving, modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (first) "Display name (optional)" else "Display name") })
                Text("Saved in this local database. You can change it later in Profile.",
                    color = palette.textSecondary, fontSize = 13.sp)
                if (failed) Text("Could not save. Check the local server and retry.", color = palette.accentRed)
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = { if (first) save("") else onCancel() }) {
                Text(if (first) "Skip" else "Cancel")
            }
        },
        confirmButton = {
            Button(enabled = current != null && !saving && name.isNotBlank() && name.trim() != current, onClick = { save(name.trim()) }) {
                Text(if (saving) "Saving..." else if (first) "Continue" else "Save name")
            }
        }
    )
}

@Composable
private fun HeaderAction(label: String, palette: ThemePalette, icon: Mark? = null,
                         iconOnly: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(8.dp)
    val fill by animateColorAsState(if (hovered && enabled) palette.bgHover else palette.bgElevated, tween(120))
    val tint = if (!enabled) palette.textMuted else if (hovered) palette.textPrimary else palette.textSecondary
    Row(Modifier.heightIn(min = 34.dp).clip(shape).background(fill)
        .border(1.dp, palette.borderStrong, shape)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (icon != null) AppIcon(icon, tint, if (iconOnly) label else null, 16.dp)
        if (!iconOnly) Text(label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AccentPicker(selected: Accent, palette: ThemePalette, choose: (Accent) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val fill by animateColorAsState(if (open || hovered) palette.accentBg else palette.bgInput, tween(120))
    Box {
        Box(Modifier.size(32.dp).clip(CircleShape).background(fill)
            .border(1.dp, palette.borderStrong, CircleShape)
            .clickable(interactionSource = interaction, indication = null) { open = true },
            contentAlignment = Alignment.Center) {
            AppIcon(Mark.Palette, palette.accent, "Accent color, ${selected.name}", 19.dp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false },
            containerColor = palette.bgCard, modifier = Modifier.width(180.dp)) {
            Text("Accent color", color = palette.textSecondary, fontWeight = FontWeight.Medium,
                fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            Accent.entries.forEach { option ->
                val color = option.shade(palette.isDark)
                DropdownMenuItem(
                    text = { Text(option.name, color = palette.textPrimary, fontSize = 14.sp) },
                    leadingIcon = { Box(Modifier.size(16.dp).background(color, CircleShape)) },
                    trailingIcon = { if (option == selected) AppIcon(Mark.Check, color) },
                    onClick = { choose(option); open = false }
                )
            }
        }
    }
}

@Composable
private fun ThemeSwitch(
    isDark: Boolean,
    palette: ThemePalette,
    onToggle: () -> Unit
) {
    Row(Modifier.clip(RoundedCornerShape(18.dp)).background(palette.bgInput)
        .border(1.dp, palette.borderStrong, RoundedCornerShape(18.dp)).padding(3.dp)) {
        for (dark in listOf(true, false)) {
            val chosen = dark == isDark
            val fill by animateColorAsState(if (chosen) palette.bgElevated else Color.Transparent, tween(160))
            val tint by animateColorAsState(if (chosen) palette.accent else palette.textMuted, tween(160))
            Box(Modifier.size(30.dp, 26.dp).clip(RoundedCornerShape(14.dp)).background(fill)
                .clickable { if (!chosen) onToggle() }, contentAlignment = Alignment.Center) {
                AppIcon(if (dark) Mark.Moon else Mark.Sun, tint,
                    if (dark) "Dark theme" else "Light theme", 16.dp)
            }
        }
    }
}

@Composable
private fun TopPill(label: String, active: Boolean, palette: ThemePalette, onClick: () -> Unit) {
    val mark = when (label) {
        "Chats", "Back" -> Mark.Sidebar
        "Import" -> Mark.Import
        "Refresh" -> Mark.Refresh
        "Models" -> Mark.Models
        "Menu" -> Mark.Menu
        else -> null
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val fill by animateColorAsState(when {
        active -> palette.accentBg
        hovered -> palette.bgHover
        else -> Color.Transparent
    }, tween(130))
    val tint = if (active) palette.accent else palette.textPrimary
    Row(Modifier.clip(RoundedCornerShape(9.dp)).background(fill)
        .clickable(interactionSource = interaction, indication = null, onClick = onClick)
        .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (mark != null) AppIcon(mark, tint, edge = 16.dp)
        Text(label, color = tint, maxLines = 1, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun TrafficLights(onClose: () -> Unit, onMinimize: () -> Unit, onMaximize: () -> Unit) {
    val group = remember { MutableInteractionSource() }
    val hovered by group.collectIsHoveredAsState()
    Row(Modifier.hoverable(group), verticalAlignment = Alignment.CenterVertically) {
        TrafficDot(TrafficClose, Mark.Close, hovered, onClose)
        TrafficDot(TrafficMin, Mark.Minimize, hovered, onMinimize)
        TrafficDot(TrafficMax, Mark.Maximize, hovered, onMaximize)
    }
}

@Composable
private fun TrafficDot(color: Color, symbol: Mark, showSymbol: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val glow by animateFloatAsState(if (hovered) 0.34f else 0f, tween(140))
    val ink by animateFloatAsState(if (showSymbol || hovered) 0.76f else 0f, tween(110))
    Box(Modifier.size(24.dp).clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            if (glow > 0f) drawCircle(Brush.radialGradient(
                0.52f to color.copy(alpha = glow), 1f to color.copy(alpha = 0f),
                center = center, radius = size.minDimension / 2f))
            drawCircle(color, radius = 7.dp.toPx())
        }
        AppIcon(symbol, Color.Black.copy(alpha = ink), symbol.name, 10.dp)
    }
}

private fun nameInitials(title: String): String {
    val words = Regex("""[\p{L}\p{N}]+""").findAll(title).map { it.value }.toList()
    return listOfNotNull(words.firstOrNull(), words.lastOrNull()?.takeIf { words.size > 1 })
        .joinToString("") { it.substring(0, it.offsetByCodePoints(0, 1)) }
        .uppercase().ifEmpty { "#" }
}

@Composable
private fun CoastThreadRow(
    title: String,
    subtitle: String,
    badge: String,
    all: Boolean = false,
    selected: Boolean,
    palette: ThemePalette,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            selected -> palette.accentBg
            hovered -> palette.bgHover.copy(alpha = 0.65f)
            else -> Color.Transparent
        },
        animationSpec = tween(120)
    )
    val border = if (selected) palette.accent.copy(alpha = 0.32f) else Color.Transparent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val initials = remember(title) { nameInitials(title) }
        Box(Modifier.size(34.dp).clip(CircleShape)
            .background(if (selected) palette.accentBg else palette.bgElevated),
            contentAlignment = Alignment.Center) {
            if (all) AppIcon(Mark.Chats, palette.accent)
            else Text(initials, fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
                maxLines = 1, color = if (selected) palette.accent else palette.textPrimary)
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (selected) palette.textPrimary else palette.textPrimary.copy(alpha = 0.9f),
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = palette.textMuted,
                fontSize = 12.sp,
                maxLines = 1
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(if (selected) palette.accentBg else palette.bgInput)
                .padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Text(
                text = badge,
                color = if (selected) palette.accent else palette.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun QuickQuestions(
    palette: ThemePalette, selected: String?, searchOnly: Boolean, empty: Boolean,
    onImport: () -> Unit, onChoose: (String) -> Unit
) {
    val options = listOf(
        Mark.Clock to "What's the latest message?",
        Mark.Count to "How many messages did I send?",
        Mark.Calendar to if (selected != null && !searchOnly) "What did we discuss yesterday?"
            else "Show messages yesterday"
    )
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(palette.accentBg),
                contentAlignment = Alignment.Center) {
                AppIcon(if (empty) Mark.Import else Mark.Chats, palette.accent, edge = 26.dp)
            }
            Spacer(Modifier.height(14.dp))
            Text(if (empty) "Add your first conversation" else "Ask about your chats",
                fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            Spacer(Modifier.height(5.dp))
            Text(if (empty) "Choose a Messenger JSON file or folder."
                else "Pick a question to edit, or type your own.",
                color = palette.textSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(18.dp))
            if (empty) {
                Button(onClick = onImport) { Text("Import messages") }
            } else {
                options.forEach { (mark, prompt) ->
                    val interaction = remember { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    val fill by animateColorAsState(if (hovered) palette.accentBg else palette.bgInput, tween(140))
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp))
                        .background(fill).border(1.dp, if (hovered) palette.accent.copy(0.4f)
                            else palette.borderSubtle, RoundedCornerShape(12.dp))
                        .clickable(interactionSource = interaction, indication = null) { onChoose(prompt) }
                        .padding(horizontal = 15.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AppIcon(mark, palette.accent)
                        Text(prompt, Modifier.weight(1f), fontSize = 14.sp, color = palette.textPrimary)
                        AppIcon(Mark.Chevron, palette.textMuted, edge = 14.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CoastChatBubble(message: ChatMessage, palette: ThemePalette) {
    val user = message.isUser
    val shape = if (user) RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp)
        else RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp)
    val accent = palette.accent
    var expanded by remember(message.id) { mutableStateOf(false) }
    var copyState by remember(message.id) { mutableStateOf("") }
    LaunchedEffect(copyState) {
        if (copyState.isNotEmpty()) {
            delay(1800)
            copyState = ""
        }
    }
    Column(Modifier.fillMaxWidth().padding(start = if (user) 28.dp else 0.dp, end = if (user) 0.dp else 18.dp),
        horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        Surface(
            color = if (user) palette.accentBg else palette.bgInput,
            shape = shape,
            border = BorderStroke(1.dp, if (user) accent.copy(0.24f) else palette.borderSubtle),
            modifier = Modifier.widthIn(max = if (user) 590.dp else 720.dp)
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                SelectionContainer {
                    Text(message.text, color = palette.textPrimary, fontSize = 14.sp, lineHeight = 22.sp)
                }
                if (!user) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (message.sources.isNotEmpty()) {
                            val count = message.sources.size
                            val angle by animateFloatAsState(if (expanded) 90f else 0f, tween(150))
                            Row(Modifier.clip(RoundedCornerShape(8.dp)).background(palette.accentBg)
                                .clickable { expanded = !expanded }.padding(horizontal = 9.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AppIcon(Mark.Papers, accent, edge = 15.dp)
                                Text(if (count == 1) "1 source" else "$count sources",
                                    color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Box(Modifier.rotate(angle)) { AppIcon(Mark.Chevron, accent, edge = 12.dp) }
                            }
                        }
                        val copied = copyState == "Copied"
                        Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                            copyState = try {
                                val clip = java.awt.datatransfer.StringSelection(message.text)
                                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(clip, null)
                                "Copied"
                            } catch (_: Exception) { "Copy failed" }
                        }.padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AppIcon(if (copied) Mark.Check else Mark.Copy,
                                if (copied) accent else palette.textSecondary, edge = 15.dp)
                            Text(copyState.ifEmpty { "Copy" }, color = if (copied) accent else palette.textSecondary,
                                fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    AnimatedVisibility(visible = expanded,
                        enter = expandVertically(tween(180)) + fadeIn(tween(140)),
                        exit = shrinkVertically(tween(150)) + fadeOut(tween(100))) {
                        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            message.sources.forEachIndexed { i, source -> CoastSourceCard(i + 1, source, palette) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoastSourceCard(index: Int, source: SourceDto, palette: ThemePalette) {
    var expanded by remember { mutableStateOf(false) }
    val transcript = source.modelName == "daily-transcript"
    val scoreText = if (transcript) "Transcript" else String.format(Locale.US, "%.3f", source.score)
    val scoreColor = when {
        source.score >= 0.65 -> palette.accent
        source.score >= 0.50 -> palette.accentAmber
        else -> palette.textSecondary
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(palette.bgCard)
            .border(1.dp, palette.borderSubtle, RoundedCornerShape(8.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val angle by animateFloatAsState(if (expanded) 90f else 0f, tween(160))
            Box(Modifier.rotate(angle)) { AppIcon(Mark.Chevron, palette.textSecondary, edge = 14.dp) }
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (transcript) "[Source $index]  Original messages" else "[$index] ${source.threadId} • msgs ${source.startMessageId}–${source.endMessageId}",
                color = palette.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = scoreText,
                color = scoreColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(150)) + fadeIn(tween(120)),
            exit = shrinkVertically(tween(130)) + fadeOut(tween(100))
        ) {
            Text(
                text = source.chunkText,
                color = palette.textPrimary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
    }
}

private fun pickImportTarget(selectDirectory: Boolean): String? {
    return try {
        if (selectDirectory) {
            val chooser = JFileChooser().apply {
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                dialogTitle = "Select Messenger Export Folder"
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                chooser.selectedFile?.absolutePath
            } else {
                null
            }
        } else {
            val dialog = FileDialog(null as Frame?, "Select Messenger JSON File", FileDialog.LOAD).apply {
                file = "*.json"
                isVisible = true
            }
            val dir = dialog.directory
            val file = dialog.file
            if (dir != null && file != null) File(dir, file).absolutePath else null
        }
    } catch (_: Exception) {
        null
    }
}

@Serializable
data class ModelOption(val name: String, val bytes: Long)

@Serializable
data class ModelMenu(
    val current: String, val models: List<ModelOption>, val ram: Long,
    val recommended: String? = null, val budget: Long
)

private fun gib(bytes: Long) = String.format(Locale.ROOT, "%.1f GiB", bytes / 1073741824.0)

@Composable
private fun ModelPicker(api: RagApiClient, p: ThemePalette, close: () -> Unit, saved: (String) -> Unit) {
    var menu by remember { mutableStateOf<ModelMenu?>(null) }
    var selected by remember { mutableStateOf("") }
    var attempt by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(attempt) {
        menu = null
        error = ""
        selected = ""
        try {
            val data = withContext(Dispatchers.IO) { requireNotNull(api.models()) }
            menu = data
            selected = data.models.firstOrNull { it.name == data.current }?.name.orEmpty()
        } catch (e: Exception) {
            error = "Could not list models. Check the local server and Ollama."
        }
    }
    AlertDialog(
        onDismissRequest = { if (!saving) close() },
        containerColor = p.bgCard,
        title = { Text("Chat model", color = p.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val data = menu
                if (data == null && error.isEmpty()) Text("Checking Ollama...", color = p.textSecondary)
                if (data != null) {
                    Text("Active: ${data.current}", color = p.textPrimary)
                    Text(if (data.ram > 0) "${gib(data.ram)} RAM. Suggestions use CPU count and file size. Actual memory use varies."
                        else "RAM unavailable. Choose a model manually.", color = p.textSecondary)
                    if (data.models.isEmpty()) Text("No compatible local chat models found. Install one in Ollama and refresh.", color = p.textPrimary)
                    else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(data.models) { model ->
                            val chosen = selected == model.name
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(if (chosen) p.accentBg else p.bgElevated)
                                .clickable(enabled = !saving) { selected = model.name; error = "" }
                                .padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(model.name, color = p.textPrimary, fontWeight = FontWeight.SemiBold)
                                    val suggested = model.name == data.recommended
                                    Text(gib(model.bytes) + if (suggested) "  /  Suggested" else "",
                                        color = if (suggested) p.accent else p.textSecondary)
                                }
                                RadioButton(selected = chosen, onClick = null)
                            }
                        }
                    }
                    if (data.budget > 0 && data.models.any { it.name == selected && it.bytes > data.budget })
                        Text("This model may run slowly or exceed available memory.", color = p.accentAmber)
                    Text("Selecting a model enables AI auto. Your search index stays unchanged.", color = p.textSecondary)
                }
                if (error.isNotEmpty()) Text(error, color = p.accentRed)
                TextButton(onClick = { attempt++ }, enabled = !saving && (menu != null || error.isNotEmpty())) {
                    Text("Refresh models")
                }
            }
        },
        dismissButton = { TextButton(onClick = close, enabled = !saving) { Text("Cancel") } },
        confirmButton = {
            Button(enabled = selected.isNotBlank() && !saving, onClick = {
                saving = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { api.models(selected) }
                        saved(selected)
                    } catch (e: Exception) {
                        error = "Could not confirm the change. Refresh models and retry."
                    } finally {
                        saving = false
                    }
                }
            }) { Text(if (saving) "Saving..." else "Use model") }
        }
    )
}

private fun Int.countLabel(noun: String) = "$this $noun" + if (this == 1) "" else "s"

fun main() = application {
    val windowState = rememberWindowState(width = 1120.dp, height = 680.dp)
    val isMaximized = windowState.placement == WindowPlacement.Maximized

    Window(
        onCloseRequest = ::exitApplication,
        title = "Local Chat RAG",
        state = windowState,
        undecorated = true,
        transparent = true
    ) {
        LaunchedEffect(window) {
            window.minimumSize = java.awt.Dimension(460, 400)
            WindowsLauncher::class.java.getResource("/app-icon.png")?.let {
                window.iconImage = javax.imageio.ImageIO.read(it)
            }
        }
        App(
            isMaximized = isMaximized,
            onClose = ::exitApplication,
            onMinimize = { windowState.isMinimized = true },
            onToggleMaximize = {
                windowState.placement = if (isMaximized) {
                    WindowPlacement.Floating
                } else {
                    WindowPlacement.Maximized
                }
            },
            draggableArea = { modifier, content ->
                WindowDraggableArea(modifier = modifier) {
                    content()
                }
            }
        )
    }
}