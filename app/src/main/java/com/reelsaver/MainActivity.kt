package com.reelsaver

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reelsaver.ui.CarouselPickerDialog
import com.reelsaver.ui.EmptyState
import com.reelsaver.ui.MediaThumb
import com.reelsaver.ui.QualityPickerDialog
import com.reelsaver.ui.ReelSaverTheme
import com.reelsaver.ui.SuccessGreen
import com.reelsaver.ui.SuccessGreenDark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {
    private var sharedText by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diagnostics.installCrashHandler(this)
        NotificationHelper.ensureChannel(this)
        handleIntent(intent)
        setContent {
            var themeMode by remember { mutableStateOf(AppStorage.getThemeMode(this)) }
            ReelSaverTheme(themeMode = themeMode) {
                ReelSaverApp(
                    sharedText = sharedText,
                    onSharedConsumed = { sharedText = "" },
                    themeMode = themeMode,
                    onThemeModeChange = { mode ->
                        themeMode = mode
                        AppStorage.setThemeMode(this, mode)
                    },
                    onSecureFlagChange = { secure ->
                        if (secure) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { sharedText = it }
        }
    }
}

@Composable
private fun ReelSaverApp(
    sharedText: String,
    onSharedConsumed: () -> Unit,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onSecureFlagChange: (Boolean) -> Unit
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var pendingLink by remember { mutableStateOf("") }

    // Protect Profiles tab from appearing in recent-apps thumbnails
    LaunchedEffect(tab) {
        onSecureFlagChange(tab == 1)
    }

    LaunchedEffect(sharedText) {
        if (sharedText.isNotBlank()) {
            pendingLink = ReelDownloader.extractUrl(sharedText)
            tab = 0
            onSharedConsumed()
        }
    }

    val navItems = listOf(
        "Home" to Icons.Filled.Home,
        "Profiles" to Icons.Filled.Person,
        "History" to Icons.Filled.History,
        "Downloads" to Icons.Filled.Download,
        "Settings" to Icons.Filled.Settings
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                navItems.forEachIndexed { index, (label, icon) ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }
        }
    ) { padding ->
        AnimatedContent(
            targetState = tab,
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "tab_transition"
        ) { currentTab ->
            when (currentTab) {
                0 -> HomeScreen(
                    incomingLink = pendingLink,
                    onIncomingConsumed = { pendingLink = "" },
                    onSaved = { refreshTick++ }
                )
                1 -> ProfileScreen(onSaved = { refreshTick++ })
                2 -> HistoryScreen(
                    refreshTick = refreshTick,
                    onRedownload = { url ->
                        pendingLink = url
                        tab = 0
                    }
                )
                3 -> DownloadsScreen(refreshTick = refreshTick)
                else -> SettingsScreen(
                    refreshTick = refreshTick,
                    themeMode = themeMode,
                    onThemeModeChange = onThemeModeChange
                )
            }
        }
    }
}

@Composable
private fun HomeScreen(
    incomingLink: String,
    onIncomingConsumed: () -> Unit,
    onSaved: () -> Unit
) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var link by rememberSaveable { mutableStateOf("") }
    var audioOnly by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var isSuccess by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    var errorDetails by remember { mutableStateOf("") }
    var lastCaption by rememberSaveable { mutableStateOf("") }
    var progress by remember { mutableFloatStateOf(-1f) }
    var currentJob by remember { mutableStateOf<Job?>(null) }
    val cancelFlag = remember { AtomicBoolean(false) }

    var pendingItems by remember { mutableStateOf<List<Media>?>(null) }
    var pendingCode by remember { mutableStateOf("") }
    var pendingSourceUrl by remember { mutableStateOf("") }
    var pendingQualityItems by remember { mutableStateOf<List<Media>?>(null) }

    val animatedProgress by animateFloatAsState(
        targetValue = if (progress < 0f) 0f else progress,
        label = "download_progress"
    )

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val successColor = if (isDark) SuccessGreenDark else SuccessGreen

    LaunchedEffect(incomingLink) {
        if (incomingLink.isNotBlank()) {
            link = incomingLink
            errorMessage = ""
            errorDetails = ""
            isSuccess = false
            statusText = ""
            onIncomingConsumed()
        }
    }

    fun startSave(items: List<Media>, code: String, sourceUrl: String, quality: VideoQuality) {
        cancelFlag.set(false)
        currentJob?.cancel()
        currentJob = scope.launch {
            busy = true
            isSuccess = false
            errorMessage = ""
            errorDetails = ""
            progress = -1f
            try {
                var firstUri: Uri? = null
                if (audioOnly) {
                    val videoItem = items.firstOrNull { it.isVideo }
                        ?: error("This post is a photo and has no audio track.")
                    statusText = "Extracting audio…"
                    firstUri = withContext(Dispatchers.IO) {
                        ReelDownloader.saveAudio(
                            ctx = ctx,
                            m = videoItem,
                            code = code,
                            quality = quality,
                            isCancelled = { cancelFlag.get() },
                            onProgress = { p -> progress = p }
                        )
                    }
                    withContext(Dispatchers.IO) {
                        AppStorage.addHistory(ctx, sourceUrl, code, "Audio (M4A)", 1)
                    }
                    NotificationHelper.notifyComplete(
                        ctx = ctx,
                        count = 1,
                        firstUri = firstUri,
                        isVideo = false,
                        isAudio = true
                    )
                    isSuccess = true
                    statusText = "Audio saved to Music/${ReelDownloader.FOLDER}"
                } else {
                    items.forEachIndexed { idx, media ->
                        statusText = "Downloading ${idx + 1} of ${items.size}…"
                        val uri = withContext(Dispatchers.IO) {
                            ReelDownloader.save(
                                ctx = ctx,
                                m = media,
                                code = code,
                                index = idx,
                                quality = quality,
                                isCancelled = { cancelFlag.get() },
                                onProgress = { p ->
                                    if (p >= 0f) {
                                        val overall = (idx + p) / items.size.toFloat()
                                        progress = overall.coerceIn(0f, 1f)
                                    } else {
                                        progress = -1f
                                    }
                                }
                            )
                        }
                        if (firstUri == null) firstUri = uri
                    }

                    val mediaType = when {
                        items.size > 1 -> "Carousel"
                        items.firstOrNull()?.isVideo == true -> "Reel / Video"
                        else -> "Photo"
                    }
                    withContext(Dispatchers.IO) {
                        AppStorage.addHistory(ctx, sourceUrl, code, mediaType, items.size)
                    }
                    NotificationHelper.notifyComplete(
                        ctx = ctx,
                        count = items.size,
                        firstUri = firstUri,
                        isVideo = items.firstOrNull()?.isVideo == true
                    )
                    isSuccess = true
                    statusText = if (items.size == 1) {
                        "Saved to your Gallery"
                    } else {
                        "Saved ${items.size} items to your Gallery"
                    }
                }
                progress = 1f
                link = ""
                onSaved()
            } catch (_: CancellationException) {
                statusText = "Download cancelled."
                progress = -1f
            } catch (e: Exception) {
                if (cancelFlag.get()) {
                    statusText = "Download cancelled."
                } else {
                    errorMessage = e.message ?: "Download failed."
                    errorDetails = "[Save: ${e.javaClass.simpleName}: ${e.message}]"
                    statusText = ""
                }
                progress = -1f
            } finally {
                busy = false
                currentJob = null
            }
        }
    }

    fun handleSelectedItems(items: List<Media>, code: String, sourceUrl: String) {
        val hasMultipleQualities = !audioOnly && items.any { it.options.size > 1 }
        if (hasMultipleQualities) {
            pendingCode = code
            pendingSourceUrl = sourceUrl
            pendingQualityItems = items
        } else {
            startSave(items, code, sourceUrl, AppStorage.getDefaultQuality(ctx))
        }
    }

    fun startFetch() {
        val inputUrl = link.trim()
        if (inputUrl.isBlank()) return
        cancelFlag.set(false)
        currentJob?.cancel()
        currentJob = scope.launch {
            busy = true
            isSuccess = false
            errorMessage = ""
            errorDetails = ""
            lastCaption = ""
            progress = -1f
            statusText = "Finding media…"
            var handedOffToSave = false
            try {
                val result = withContext(Dispatchers.IO) { ReelDownloader.fetch(ctx, inputUrl) }
                if (result.caption.isNotBlank()) {
                    lastCaption = result.caption
                }
                if (result.items.size > 1 && !audioOnly) {
                    pendingCode = result.shortcode
                    pendingSourceUrl = inputUrl
                    pendingItems = result.items
                    statusText = "Found ${result.items.size} items — choose what to save"
                } else {
                    handedOffToSave = true
                    handleSelectedItems(result.items, result.shortcode, inputUrl)
                    return@launch
                }
            } catch (_: CancellationException) {
                statusText = "Cancelled."
            } catch (fe: FetchException) {
                errorMessage = fe.userMessage
                errorDetails = ReelParser.scrubSecrets(fe.details)
                Diagnostics.recordError(ctx, "${fe.userMessage} ${errorDetails}")
                statusText = ""
            } catch (e: Exception) {
                errorMessage = e.message ?: "Something went wrong."
                errorDetails = ReelParser.scrubSecrets("[Error: ${e.javaClass.simpleName}: ${e.message}]")
                Diagnostics.recordError(ctx, errorDetails)
                statusText = ""
            } finally {
                if (!handedOffToSave || pendingQualityItems != null) {
                    busy = false
                    currentJob = null
                }
            }
        }
    }

    pendingItems?.let { items ->
        CarouselPickerDialog(
            items = items,
            onDismiss = { pendingItems = null },
            onDownload = { chosen ->
                val code = pendingCode
                val src = pendingSourceUrl
                pendingItems = null
                handleSelectedItems(chosen, code, src)
            }
        )
    }

    pendingQualityItems?.let { items ->
        QualityPickerDialog(
            defaultQuality = AppStorage.getDefaultQuality(ctx),
            onDismiss = { pendingQualityItems = null },
            onSelect = { selectedQuality ->
                val code = pendingCode
                val src = pendingSourceUrl
                pendingQualityItems = null
                startSave(items, code, src, selectedQuality)
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(R.drawable.ic_logo),
            contentDescription = "Reel Saver logo",
            modifier = Modifier.size(84.dp)
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = "Instagram\nReel Downloader",
            fontSize = 28.sp,
            lineHeight = 33.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Save public Reels, videos and photos straight to your Gallery",
            textAlign = TextAlign.Center,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(26.dp))

        OutlinedTextField(
            value = link,
            onValueChange = {
                link = it
                if (errorMessage.isNotEmpty()) {
                    errorMessage = ""
                    errorDetails = ""
                }
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            leadingIcon = { Icon(Icons.Filled.Link, contentDescription = null) },
            trailingIcon = {
                if (link.isNotEmpty() && !busy) {
                    IconButton(onClick = { link = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear link")
                    }
                }
            },
            placeholder = { Text("Paste Instagram link…") }
        )

        Spacer(Modifier.height(14.dp))

        Button(
            onClick = { startFetch() },
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            enabled = link.isNotBlank() && !busy,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(10.dp))
                Text("Working…", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            } else {
                Icon(
                    if (audioOnly) Icons.Filled.Audiotrack else Icons.Filled.Download,
                    contentDescription = null
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (audioOnly) "Extract Audio (M4A)" else "Download",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        FilterChip(
            selected = audioOnly,
            onClick = { audioOnly = !audioOnly },
            enabled = !busy,
            leadingIcon = {
                Icon(
                    imageVector = if (audioOnly) Icons.Filled.Check else Icons.Filled.Audiotrack,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            label = { Text("Audio only (M4A)") }
        )

        AnimatedVisibility(visible = busy) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (progress >= 0f) {
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "$statusText ${(animatedProgress * 100).toInt()}%",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (statusText.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = statusText,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(onClick = {
                    cancelFlag.set(true)
                    currentJob?.cancel()
                    busy = false
                }) {
                    Text("Cancel")
                }
            }
        }

        Text(
            text = "or",
            modifier = Modifier.padding(10.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        FilledTonalButton(
            onClick = {
                val clipText = clipboard.getText()?.text
                if (!clipText.isNullOrBlank()) {
                    link = ReelDownloader.extractUrl(clipText)
                    errorMessage = ""
                    errorDetails = ""
                } else {
                    Toast.makeText(ctx, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(14.dp),
            enabled = !busy
        ) {
            Icon(Icons.Filled.ContentPaste, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Paste from Clipboard")
        }

        AnimatedVisibility(visible = !busy && statusText.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp),
                shape = RoundedCornerShape(12.dp),
                color = if (isSuccess) successColor.copy(alpha = 0.12f)
                else MaterialTheme.colorScheme.surfaceVariant
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (isSuccess) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = successColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = statusText,
                        fontSize = 14.sp,
                        fontWeight = if (isSuccess) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSuccess) successColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        AnimatedVisibility(visible = !busy && lastCaption.isNotEmpty()) {
            OutlinedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Caption",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(lastCaption))
                            Toast.makeText(ctx, "Caption copied", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(
                                Icons.Filled.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Copy caption", fontSize = 12.sp)
                        }
                    }
                    Text(
                        text = lastCaption,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        AnimatedVisibility(visible = !busy && errorMessage.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = errorMessage,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        textAlign = TextAlign.Center
                    )
                    if (errorDetails.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = errorDetails,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val fullReport = "$errorMessage\n$errorDetails\nLink: ${link.trim()}"
                                clipboard.setText(AnnotatedString(fullReport))
                                Toast.makeText(ctx, "Error details copied", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Icon(
                                Icons.Filled.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Copy error details", fontSize = 12.sp)
                        }
                        TextButton(onClick = { startFetch() }) {
                            Text("Retry", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryScreen(
    refreshTick: Int,
    onRedownload: (String) -> Unit
) {
    val ctx = LocalContext.current
    var entries by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshTick, tick) {
        entries = withContext(Dispatchers.IO) { AppStorage.getHistory(ctx) }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "History",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (entries.isNotEmpty()) {
                TextButton(onClick = {
                    AppStorage.clearHistory(ctx)
                    tick++
                }) {
                    Text("Clear all")
                }
            }
        }

        if (entries.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.History,
                title = "No history yet",
                subtitle = "Links you download will appear here so you can re-download them anytime."
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(entries, key = { it.id }) { entry ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (entry.mediaType == "Photo") Icons.Filled.Image
                                else if (entry.mediaType == "Carousel") Icons.Filled.Collections
                                else Icons.Filled.Videocam,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "${entry.mediaType} • ${entry.itemCount} item(s)",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                )
                                Text(
                                    text = entry.url,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = DateUtils.getRelativeTimeSpanString(entry.dateMillis).toString(),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onRedownload(entry.url) }) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Re-download")
                            }
                            IconButton(onClick = {
                                AppStorage.deleteHistoryItem(ctx, entry.id)
                                tick++
                            }) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = "Remove from history",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadsScreen(refreshTick: Int) {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf<List<DownloadedItem>>(emptyList()) }
    var pendingDelete by remember { mutableStateOf<DownloadedItem?>(null) }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshTick, tick) {
        items = withContext(Dispatchers.IO) { ReelDownloader.list(ctx) }
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete file?") },
            text = { Text("This will permanently remove \"${item.name}\" from your device.") },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { ctx.contentResolver.delete(item.uri, null, null) }
                    pendingDelete = null
                    tick++
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }

    Column(Modifier.fillMaxSize()) {
        Text(
            text = "Downloads",
            modifier = Modifier.padding(20.dp),
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        if (items.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.FolderOpen,
                title = "Nothing saved yet",
                subtitle = "Reels and photos you save will appear here and in your phone Gallery."
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(items, key = { it.uri.toString() }) { item ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val mime = when {
                                    item.isAudio -> "audio/*"
                                    item.isVideo -> "video/*"
                                    else -> "image/*"
                                }
                                runCatching {
                                    ctx.startActivity(
                                        Intent(Intent.ACTION_VIEW)
                                            .setDataAndType(item.uri, mime)
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    )
                                }
                            },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (item.isAudio) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Filled.Audiotrack,
                                        contentDescription = "Audio",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            } else {
                                MediaThumb(
                                    uri = item.uri,
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val typeLabel = when {
                                    item.isAudio -> "Audio"
                                    item.isVideo -> "Video"
                                    else -> "Photo"
                                }
                                Text(
                                    text = "%.1f MB • %s • %s".format(
                                        item.sizeMb,
                                        typeLabel,
                                        DateUtils.getRelativeTimeSpanString(item.date)
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 13.sp
                                )
                            }
                            IconButton(onClick = { pendingDelete = item }) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = "Delete",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    refreshTick: Int,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit
) {
    val ctx = LocalContext.current
    var defaultQuality by remember { mutableStateOf(AppStorage.getDefaultQuality(ctx)) }
    var notificationsEnabled by remember { mutableStateOf(AppStorage.getNotificationsEnabled(ctx)) }
    var storageSummary by remember { mutableStateOf(0 to 0.0) }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsEnabled = granted
        AppStorage.setNotificationsEnabled(ctx, granted)
    }

    LaunchedEffect(refreshTick) {
        storageSummary = withContext(Dispatchers.IO) { ReelDownloader.storageSummary(ctx) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold)

        // Default Quality Card
        OutlinedCard(
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Default download quality", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Used when saving posts that offer multiple resolutions.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VideoQuality.entries.forEach { q ->
                        FilterChip(
                            selected = defaultQuality == q,
                            onClick = {
                                defaultQuality = q
                                AppStorage.setDefaultQuality(ctx, q)
                            },
                            label = { Text(q.label, fontSize = 12.sp) }
                        )
                    }
                }
            }
        }

        // Notifications & Theme Card
        OutlinedCard(
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Download notifications", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Show a notification when saving finishes.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = notificationsEnabled,
                        onCheckedChange = { checked ->
                            if (checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !NotificationHelper.hasPermission(ctx)
                            ) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                notificationsEnabled = checked
                                AppStorage.setNotificationsEnabled(ctx, checked)
                            }
                        }
                    )
                }

                HorizontalDivider(Modifier.padding(vertical = 14.dp))

                Text("Appearance", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                            label = { Text(mode.label.substringBefore(" "), fontSize = 12.sp) }
                        )
                    }
                }
            }
        }

        // Storage Info Card
        OutlinedCard(
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Storage", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "${storageSummary.first} saved item(s) • %.1f MB used".format(storageSummary.second),
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Videos: Movies/${ReelDownloader.FOLDER}\nPhotos: Pictures/${ReelDownloader.FOLDER}\nAudio: Music/${ReelDownloader.FOLDER}",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Diagnostics Card
        OutlinedCard(
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            val clipboard = LocalClipboardManager.current
            var diagTick by remember { mutableIntStateOf(0) }
            val report = remember(diagTick) { Diagnostics.buildReport(ctx) }
            Column(Modifier.padding(16.dp)) {
                Text("Diagnostics", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Stored locally only. Cookies and tokens are automatically redacted.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = report,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        clipboard.setText(AnnotatedString(report))
                        Toast.makeText(ctx, "Diagnostics copied", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy error details", fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        Diagnostics.clearAll(ctx)
                        diagTick++
                        Toast.makeText(ctx, "Diagnostics cleared", Toast.LENGTH_SHORT).show()
                    }) {
                        Text("Clear", fontSize = 12.sp)
                    }
                }
            }
        }

        // About Card
        OutlinedCard(
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("How to share from Instagram", fontWeight = FontWeight.SemiBold)
                Text(
                    "Tap Share › Reel Saver in Instagram to fill the link automatically.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Text("About", fontWeight = FontWeight.SemiBold)
                Text(
                    "Reel Saver v2.4.0",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Public posts only. Only download content you own or have permission to save.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
