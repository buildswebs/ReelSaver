package com.reelsaver

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.reelsaver.ui.SuccessGreen
import com.reelsaver.ui.SuccessGreenDark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginWebView(onLoggedIn: () -> Unit, onCancel: () -> Unit) {
    var loadProgress by remember { mutableIntStateOf(0) }
    var pageError by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            Text(
                text = "You are typing on Instagram's own page",
                modifier = Modifier.weight(1f),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            TextButton(onClick = { if (InstaSession.isLoggedIn()) onLoggedIn() }) {
                Text("Done")
            }
        }
        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            HorizontalDivider()
        }

        if (pageError.isNotBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = pageError,
                        modifier = Modifier.weight(1f),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    TextButton(onClick = {
                        pageError = ""
                        webViewRef?.loadUrl("https://www.instagram.com/accounts/login/")
                    }) {
                        Text("Retry")
                    }
                }
            }
        }

        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(AndroidColor.WHITE)
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)

                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loadProgress = newProgress
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            if (request?.isForMainFrame != true) return false
                            val uri = request.url ?: return true
                            val scheme = uri.scheme?.lowercase() ?: return true
                            if (scheme != "https") return true
                            val allowed = ReelParser.isAllowedWebViewHost(uri.host)
                            if (!allowed) {
                                pageError = "Blocked navigation to ${uri.host}"
                            }
                            return !allowed
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (request?.isForMainFrame == true) {
                                pageError = "Couldn't load Instagram: ${error?.description ?: "network error"}"
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            runCatching { CookieManager.getInstance().flush() }
                            if (InstaSession.isLoggedIn()) onLoggedIn()
                        }
                    }
                    webViewRef = this
                    loadUrl("https://www.instagram.com/accounts/login/")
                }
            }
        )
    }
}

@Composable
fun ProfileScreen(onSaved: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val successColor = if (isDark) SuccessGreenDark else SuccessGreen

    var loggedIn by remember { mutableStateOf(InstaSession.isLoggedIn()) }
    var showLogin by remember { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var profile by remember { mutableStateOf<Profile?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<Media>>(emptyList()) }
    var next by remember { mutableStateOf<String?>(null) }
    var highlights by remember { mutableStateOf<List<Highlight>>(emptyList()) }
    var selected by remember { mutableStateOf(setOf<Int>()) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    fun fullLogout(context: Context) {
        activeJob?.cancel()
        InstaSession.logout()
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching {
            WebView(context).apply {
                clearCache(true)
                clearHistory()
                clearFormData()
                destroy()
            }
        }
        loggedIn = false
        profile = null
        items = emptyList()
        highlights = emptyList()
        selected = emptySet()
        msg = ""
    }

    fun task(block: suspend () -> Unit) {
        activeJob?.cancel()
        activeJob = scope.launch {
            busy = true
            msg = ""
            try {
                block()
            } catch (_: CancellationException) {
                // Cancelled by tab switch or logout
            } catch (e: Exception) {
                msg = ReelParser.scrubSecrets(e.message ?: "Something went wrong")
                Diagnostics.recordError(ctx, "Profiles: $msg")
                if (msg.contains("log in again", ignoreCase = true)) {
                    loggedIn = false
                }
            } finally {
                busy = false
            }
        }
    }

    suspend fun load(t: Int, more: Boolean) {
        val p = profile ?: return
        if (!more) {
            items = emptyList()
            next = null
            selected = emptySet()
            highlights = emptyList()
        }
        when (t) {
            0, 1 -> {
                val r = withContext(Dispatchers.IO) {
                    if (t == 0) ProfileApi.posts(p.id, if (more) next else null)
                    else ProfileApi.reels(p.id, if (more) next else null)
                }
                items = items + r.items
                next = r.next
                if (items.isEmpty()) msg = "Nothing found here"
            }
            2 -> {
                items = withContext(Dispatchers.IO) { ProfileApi.stories(p.id) }
                if (items.isEmpty()) msg = "No active stories right now"
            }
            3 -> {
                highlights = withContext(Dispatchers.IO) { ProfileApi.highlights(p.id) }
                if (highlights.isEmpty()) msg = "No highlights"
            }
        }
    }

    suspend fun download(list: List<Media>) {
        val p = profile ?: return
        val n = list.size
        val quality = AppStorage.getDefaultQuality(ctx)
        list.forEachIndexed { i, m ->
            msg = "Saving ${i + 1} of $n…"
            withContext(Dispatchers.IO) {
                ReelDownloader.save(ctx, m, p.username, i, quality = quality)
            }
            if (i < n - 1) delay(Random.nextLong(300, 800))
        }
        msg = "✓ Saved $n item(s) to your Gallery"
        onSaved()
    }

    if (showLogin) {
        LoginWebView(
            onLoggedIn = {
                loggedIn = true
                showLogin = false
            },
            onCancel = { showLogin = false }
        )
        return
    }

    if (!loggedIn) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                Icons.Filled.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(64.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text("Profiles", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Log in to download posts, reels, stories and highlights from accounts you can view.\n\n" +
                    "• You log in on Instagram's own page. This app never sees your password.\n" +
                    "• Your session stays on this phone. Log out any time.\n" +
                    "• Instagram doesn't allow automated access, so an account can get restricted. A spare account is the safer choice.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = { showLogin = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Log in with Instagram", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            if (msg.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    msg,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }

    val tabs = listOf("Posts", "Reels", "Stories", "Highlights")
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Row(
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Profiles",
                        modifier = Modifier.weight(1f),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = { fullLogout(ctx) }) {
                        Text("Log out")
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        placeholder = { Text("Username or profile link") }
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            task {
                                profile = withContext(Dispatchers.IO) { ProfileApi.profile(input) }
                                tab = 0
                                load(0, false)
                            }
                        },
                        enabled = input.isNotBlank() && !busy,
                        modifier = Modifier.height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        if (busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Filled.Search, contentDescription = "Search")
                        }
                    }
                }

                profile?.let { p ->
                    Row(
                        modifier = Modifier.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = p.pic,
                            contentDescription = null,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentScale = ContentScale.Crop
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = p.fullName.ifBlank { p.username },
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "@${p.username}",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp
                            )
                        }
                    }

                    TabRow(
                        selectedTabIndex = tab,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        tabs.forEachIndexed { i, t ->
                            Tab(
                                selected = tab == i,
                                onClick = {
                                    tab = i
                                    task { load(i, false) }
                                },
                                text = {
                                    Text(
                                        t,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }

                    if (tab == 3) {
                        highlights.forEach { h ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        task {
                                            items = withContext(Dispatchers.IO) {
                                                ProfileApi.highlightItems(h.id)
                                            }
                                            selected = emptySet()
                                        }
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AsyncImage(
                                    model = h.cover,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentScale = ContentScale.Crop
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(h.title.ifBlank { "Highlight" })
                            }
                        }
                    }

                    if (items.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                enabled = selected.isNotEmpty() && !busy,
                                onClick = {
                                    val chosen = selected.sorted().map { items[it] }
                                    task { download(chosen) }
                                }
                            ) {
                                Text("Selected (${selected.size})", fontSize = 12.sp)
                            }
                            Button(
                                enabled = !busy,
                                onClick = {
                                    val all = items
                                    task { download(all) }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary
                                )
                            ) {
                                Text("All (${items.size})", fontSize = 12.sp)
                            }
                            if (next != null && tab < 2) {
                                TextButton(
                                    enabled = !busy,
                                    onClick = { task { load(tab, true) } }
                                ) {
                                    Text("Load more", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                if (msg.isNotBlank()) {
                    Text(
                        text = msg,
                        modifier = Modifier.padding(vertical = 6.dp),
                        fontSize = 13.sp,
                        color = when {
                            msg.startsWith("✓") -> successColor
                            msg.startsWith("Saving") -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.error
                        }
                    )
                }
            }
        }

        itemsIndexed(items) { i, m ->
            val isSelected = i in selected
            Box(
                modifier = Modifier
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable {
                        selected = if (isSelected) selected - i else selected + i
                    }
            ) {
                if (m.thumb.isNotBlank()) {
                    AsyncImage(
                        model = m.thumb,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }
                if (m.isVideo) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = "Video",
                        tint = Color.White,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(28.dp)
                    )
                }
                if (isSelected) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                    ) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = "Selected",
                            tint = Color.White,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                        )
                    }
                }
            }
        }
    }
}
