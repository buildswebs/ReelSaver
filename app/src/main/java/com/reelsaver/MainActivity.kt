package com.reelsaver

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.text.format.DateUtils
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Red = Color(0xFFE8294C)

class MainActivity : ComponentActivity() {
    private var shared by mutableStateOf("")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
        setContent { MaterialTheme(colorScheme = lightColorScheme(primary = Red)) { App(shared) { shared = "" } } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }
    private fun handle(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT)?.let { shared = it }
    }
}

@Composable
fun App(shared: String, onShared: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    Scaffold(
        containerColor = Color.White,
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                listOf("Home" to Icons.Filled.Home, "Downloads" to Icons.Filled.Download, "Settings" to Icons.Filled.Settings)
                    .forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(
                            selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, label) }, label = { Text(label) },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = Red, selectedTextColor = Red, indicatorColor = Color.Transparent)
                        )
                    }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> HomeScreen(shared, onShared) { refresh++ }
                1 -> DownloadsScreen(refresh)
                else -> SettingsScreen()
            }
        }
    }
}

@Composable
fun HomeScreen(shared: String, onShared: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var link by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var ok by remember { mutableStateOf(true) }
    var pending by remember { mutableStateOf<List<Media>?>(null) }
    var pendingCode by remember { mutableStateOf("") }

    LaunchedEffect(shared) { if (shared.isNotBlank()) { link = ReelDownloader.extractUrl(shared); onShared() } }

    suspend fun saveAll(items: List<Media>, code: String) {
        items.forEachIndexed { i, m ->
            status = "Downloading ${i + 1} of ${items.size}…"
            withContext(Dispatchers.IO) { ReelDownloader.save(ctx, m, code, i) }
        }
        ok = true; status = "✓ Saved ${items.size} item(s) to your Gallery"; link = ""; onSaved()
    }
    fun launchTask(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            try { block() } catch (e: Exception) { ok = false; status = e.message ?: "Something went wrong" }
            busy = false
        }
    }

    pending?.let { items ->
        var selected by remember(items) { mutableStateOf(setOf<Int>()) }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("This post has ${items.size} items") },
            text = {
                Column {
                    Text("Tap to select, or download everything.", color = Color.Gray, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    LazyVerticalGrid(
                        GridCells.Fixed(3), Modifier.height(300.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(items) { i, m ->
                            Box(
                                Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(Color(0xFFEEEEEE))
                                    .clickable { selected = if (i in selected) selected - i else selected + i }
                            ) {
                                if (m.thumb.isNotBlank()) AsyncImage(model = m.thumb, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                if (m.isVideo) Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.align(Alignment.Center).size(30.dp))
                                if (i in selected) Box(Modifier.fillMaxSize().background(Red.copy(alpha = 0.4f))) {
                                    Icon(Icons.Filled.CheckCircle, null, tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = selected.isNotEmpty(), onClick = {
                    val chosen = selected.sorted().map { items[it] }
                    pending = null
                    launchTask { saveAll(chosen, pendingCode) }
                }) { Text("Download selected (${selected.size})") }
            },
            dismissButton = {
                TextButton(onClick = { pending = null; launchTask { saveAll(items, pendingCode) } }) { Text("Download all") }
            }
        )
    }

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Image(painterResource(R.drawable.ic_logo), "Reel Saver logo", Modifier.size(88.dp))
        Spacer(Modifier.height(14.dp))
        Text("Instagram\nReel Downloader", fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text("Save Reels, videos and photo posts to your Gallery", textAlign = TextAlign.Center, color = Color.Gray)
        Spacer(Modifier.height(26.dp))
        OutlinedTextField(
            link, { link = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp),
            leadingIcon = { Icon(Icons.Filled.Link, null) }, placeholder = { Text("Paste Instagram link…") }
        )
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = {
                launchTask {
                    ok = true; status = "Finding media…"
                    val (code, list) = withContext(Dispatchers.IO) { ReelDownloader.fetch(link) }
                    if (list.size > 1) { pending = list; pendingCode = code; status = "Found ${list.size} items — choose what to download" }
                    else saveAll(list, code)
                }
            },
            modifier = Modifier.fillMaxWidth().height(54.dp), enabled = link.isNotBlank() && !busy,
            shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = Red)
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
            else { Icon(Icons.Filled.Download, null); Spacer(Modifier.width(8.dp)); Text("Download", fontSize = 17.sp) }
        }
        Text("or", Modifier.padding(10.dp), color = Color.Gray)
        FilledTonalButton(
            onClick = { clipboard.getText()?.text?.let { link = ReelDownloader.extractUrl(it) } },
            modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)
        ) { Icon(Icons.Filled.ContentPaste, null); Spacer(Modifier.width(8.dp)); Text("Paste from Clipboard") }
        if (status.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text(status, textAlign = TextAlign.Center, fontSize = if (ok) 15.sp else 13.sp,
                color = if (!ok) Color(0xFFB3261E) else if (status.startsWith("✓")) Color(0xFF2E7D32) else Color.DarkGray)
        }
    }
}

@Composable
fun Thumb(uri: android.net.Uri, modifier: Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.loadThumbnail(uri, Size(160, 160), null) }.getOrNull() }
    }
    bmp?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop) }
        ?: Box(modifier.background(Color(0xFFEEEEEE)))
}

@Composable
fun DownloadsScreen(refresh: Int) {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf<List<Item>>(emptyList()) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh, tick) { items = withContext(Dispatchers.IO) { ReelDownloader.list(ctx) } }
    Column(Modifier.fillMaxSize()) {
        Text("Downloads", Modifier.padding(20.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        if (items.isEmpty()) Text("Nothing saved yet.", Modifier.padding(20.dp), color = Color.Gray)
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items) { v ->
                Card(
                    Modifier.fillMaxWidth().clickable {
                        runCatching {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(v.uri, if (v.isVideo) "video/*" else "image/*")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }
                    },
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF7F7F8))
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Thumb(v.uri, Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(v.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text("%.1f MB • %s • %s".format(v.sizeMb, if (v.isVideo) "Video" else "Photo", DateUtils.getRelativeTimeSpanString(v.date)),
                                color = Color.Gray, fontSize = 13.sp)
                        }
                        IconButton(onClick = { runCatching { ctx.contentResolver.delete(v.uri, null, null) }; tick++ }) {
                            Icon(Icons.Filled.Delete, "Delete", tint = Color.Gray)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen() {
    Column(Modifier.padding(20.dp)) {
        Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(20.dp))
        OutlinedCard(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, Color(0xFFE5E5E5))) {
            Column(Modifier.padding(16.dp)) {
                Text("Save location", fontWeight = FontWeight.SemiBold)
                Text("Videos: Movies/${ReelDownloader.FOLDER}\nPhotos: Pictures/${ReelDownloader.FOLDER}", color = Color.Gray)
                Spacer(Modifier.height(14.dp))
                Text("Tip", fontWeight = FontWeight.SemiBold)
                Text("In Instagram, tap Share › Reel Saver to fill the link automatically.", color = Color.Gray)
                Spacer(Modifier.height(14.dp))
                Text("About", fontWeight = FontWeight.SemiBold); Text("Reel Saver v2.0.0", color = Color.Gray)
                Spacer(Modifier.height(14.dp))
                Text("Only download content you own or have permission to save.", color = Color.Gray, fontSize = 13.sp)
            }
        }
    }
}
