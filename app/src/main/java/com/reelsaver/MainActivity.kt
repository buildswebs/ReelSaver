package com.reelsaver

import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Red = Color(0xFFE8294C)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shared = if (intent?.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT) else null
        setContent { MaterialTheme(colorScheme = lightColorScheme(primary = Red)) { App(shared ?: "") } }
    }
}

@Composable
fun App(initialLink: String) {
    var tab by remember { mutableIntStateOf(0) }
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
                0 -> HomeScreen(initialLink) { refresh++ }
                1 -> DownloadsScreen(refresh)
                else -> SettingsScreen()
            }
        }
    }
}

@Composable
fun HomeScreen(initialLink: String, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf(initialLink) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    fun download() {
        if (busy) return
        busy = true; status = "Finding video…"
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val (code, url) = ReelDownloader.videoUrl(link.trim())
                    withContext(Dispatchers.Main) { status = "Downloading…" }
                    ReelDownloader.saveToGallery(ctx, url, code)
                }
                status = "✓ Saved to your Gallery (Movies/${ReelDownloader.FOLDER})"; link = ""; onSaved()
            } catch (e: Exception) { status = e.message ?: "Something went wrong" }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Filled.Download, null, tint = Red, modifier = Modifier.size(72.dp))
        Spacer(Modifier.height(12.dp))
        Text("Instagram\nReel Downloader", fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text("Download Reels easily and save them to your phone", textAlign = TextAlign.Center, color = Color.Gray)
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            link, { link = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp),
            leadingIcon = { Icon(Icons.Filled.Link, null) }, placeholder = { Text("Paste Instagram Reel Link…") }
        )
        Spacer(Modifier.height(14.dp))
        Button(
            ::download, Modifier.fillMaxWidth().height(54.dp), enabled = link.isNotBlank() && !busy,
            shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = Red)
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
            else { Icon(Icons.Filled.Download, null); Spacer(Modifier.width(8.dp)); Text("Download", fontSize = 17.sp) }
        }
        Text("or", Modifier.padding(10.dp), color = Color.Gray)
        FilledTonalButton(
            { clipboard.getText()?.text?.let { link = it } }, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)
        ) { Icon(Icons.Filled.ContentPaste, null); Spacer(Modifier.width(8.dp)); Text("Paste from Clipboard") }
        if (status.isNotEmpty()) { Spacer(Modifier.height(16.dp)); Text(status, textAlign = TextAlign.Center, color = if (status.startsWith("✓")) Color(0xFF2E7D32) else Color.DarkGray) }
    }
}

@Composable
fun DownloadsScreen(refresh: Int) {
    val ctx = LocalContext.current
    val items = remember(refresh) { ReelDownloader.list(ctx) }
    Column(Modifier.fillMaxSize()) {
        Text("Downloads", Modifier.padding(20.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        if (items.isEmpty()) Text("No reels yet.", Modifier.padding(20.dp), color = Color.Gray)
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items) { v ->
                Card(
                    Modifier.fillMaxWidth().clickable {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(v.uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    },
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF7F7F8))
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PlayCircle, null, tint = Red, modifier = Modifier.size(40.dp))
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(v.name, fontWeight = FontWeight.SemiBold)
                            Text("%.1f MB • MP4 • %s".format(v.sizeMb, DateUtils.getRelativeTimeSpanString(v.date)), color = Color.Gray, fontSize = 13.sp)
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
                Text("Save location", fontWeight = FontWeight.SemiBold); Text("Gallery › Movies/${ReelDownloader.FOLDER}", color = Color.Gray)
                Spacer(Modifier.height(14.dp))
                Text("About", fontWeight = FontWeight.SemiBold); Text("Reel Saver v1.0.0", color = Color.Gray)
                Spacer(Modifier.height(14.dp))
                Text("Only download content you own or have permission to save.", color = Color.Gray, fontSize = 13.sp)
            }
        }
    }
}
