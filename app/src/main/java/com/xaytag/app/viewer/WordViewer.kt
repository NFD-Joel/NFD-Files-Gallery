package com.xaytag.app.viewer

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.xaytag.app.R
import com.xaytag.app.core.WordError
import com.xaytag.app.core.WordFile
import com.xaytag.app.core.readWord
import com.xaytag.app.data.mimeOf
import com.xaytag.app.data.shareIntent
import com.xaytag.app.data.shareUri
import com.xaytag.app.ui.Action
import com.xaytag.app.ui.Actions
import com.xaytag.app.ui.Hint
import com.xaytag.app.ui.toast
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Zeigt eine fertige Seite. Kein Skript, kein Netz, kein Zugriff auf Dateien: nur der Text und die Bilder aus dem Dokument.
 * Ein Link öffnet sich im Browser, und nur, wenn man ihn antippt.
 */
@SuppressLint("ViewConstructor")
private class Paper(context: Context, val doc: WordFile, private val seen: (Int, Int) -> Unit) : WebView(context) {
    var place = 0f; private var ready = false
    init {
        settings.apply {
            javaScriptEnabled = false; allowFileAccess = false; allowContentAccess = false; blockNetworkLoads = true; cacheMode = WebSettings.LOAD_NO_CACHE; safeBrowsingEnabled = false
            builtInZoomControls = true; displayZoomControls = false; useWideViewPort = true; loadWithOverviewMode = true
        }
        setFindListener { at, all, done -> if (done) seen(at, all) }
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val p = doc.pictures[request.url.toString().removePrefix(WordFile.PICTURES)]
                return WebResourceResponse(p?.mime ?: "text/plain", null, ByteArrayInputStream(p?.bytes ?: ByteArray(0)))
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.hasGesture() && request.url.scheme in setOf("http", "https", "mailto")) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }.onFailure { toast(context, "No app can open this link") }
                return true
            }
            override fun onPageCommitVisible(view: WebView, url: String?) { settle(0) }
        }
    }
    /** Nach dem Umschalten oder Drehen wieder an dieselbe Stelle. Die Höhe steht erst fest, wenn alles gezeichnet ist. */
    private fun settle(n: Int) { postDelayed({ if (place > 0f) scrollTo(0, (place * computeVerticalScrollRange()).toInt()); if (n < 4) settle(n + 1) else ready = true }, 60) }
    @Suppress("DEPRECATION")
    fun show(reading: Boolean) {
        ready = false
        // Im dunklen Design wird nur beim Lesen umgefärbt, die Papieransicht bleibt Papier.
        if (Build.VERSION.SDK_INT >= 33) settings.isAlgorithmicDarkeningAllowed = reading
        loadDataWithBaseURL(WordFile.PICTURES, doc.page(reading), "text/html", "utf-8", null)
    }
    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) { super.onScrollChanged(l, t, oldl, oldt); if (ready) place = t.toFloat() / computeVerticalScrollRange().coerceAtLeast(1) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WordViewer(source: Source, close: () -> Unit) {
    val context = LocalContext.current; val colors = MaterialTheme.colorScheme
    val prefs = remember { context.getSharedPreferences("word", Context.MODE_PRIVATE) }
    val result by produceState<Result<WordFile>?>(null, source) {
        value = withContext(Dispatchers.IO) {
            runCatching { source.open(context).use(::readWord) }.recoverCatching { e ->
                throw if (e is WordError) e else IOException(if (e is OutOfMemoryError) "This document is too large." else "This document can't be opened. It may be damaged.", e)
            }
        }
    }
    val doc = result?.getOrNull()
    var reading by remember { mutableStateOf(prefs.getBoolean("reading", true)) }
    var place by rememberSaveable { mutableFloatStateOf(0f) }
    var search by remember { mutableStateOf<String?>(null) }
    var hits by remember { mutableStateOf(0 to 0) }
    val paper = remember(doc) { doc?.let { d -> runCatching { Paper(context, d) { at, all -> hits = at to all }.also { it.place = place } }.onFailure { android.util.Log.e("NFD", "WebView", it) }.getOrNull() } }
    DisposableEffect(paper) { onDispose { paper?.let { place = it.place; it.stopLoading(); it.destroy() } } }
    LaunchedEffect(paper, reading) { paper?.show(reading) }
    fun stop() { search = null; paper?.clearMatches(); hits = 0 to 0 }
    BackHandler(search != null, ::stop)
    LaunchedEffect(search, paper, reading) { val q = search ?: return@LaunchedEffect; delay(250); if (q.isBlank()) { paper?.clearMatches(); hits = 0 to 0 } else paper?.findAllAsync(q.trim()) }

    Scaffold(
        topBar = {
            val q = search
            if (q == null) TopAppBar(
                title = { Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(close) { Icon(painterResource(R.drawable.back), "Back") } },
            ) else {
                val focus = remember { FocusRequester() }; val keys = LocalFocusManager.current
                LaunchedEffect(Unit) { focus.requestFocus() }
                TopAppBar(
                    title = {
                        BasicTextField(
                            q, { search = it }, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Search text" }, singleLine = true, textStyle = MaterialTheme.typography.titleMedium.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { keys.clearFocus() },
                            decorationBox = { field -> Box { if (q.isEmpty()) Text("Search", color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleMedium); field() } },
                        )
                    },
                    navigationIcon = { IconButton(::stop) { Icon(painterResource(R.drawable.close), "Close search") } },
                    actions = {
                        if (q.isNotBlank()) Text(if (hits.second == 0) "None" else "${hits.first + 1} / ${hits.second}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                        IconButton({ keys.clearFocus(); paper?.findNext(false) }, enabled = hits.second > 1) { Icon(painterResource(R.drawable.up), "Previous") }
                        IconButton({ keys.clearFocus(); paper?.findNext(true) }, enabled = hits.second > 1) { Icon(painterResource(R.drawable.down), "Next") }
                    },
                )
            }
        },
        bottomBar = {
            if (paper != null && search == null) Actions {
                Action(R.drawable.search, "Search") { search = "" }
                Action(R.drawable.file, "Page view", !reading) { reading = !reading; prefs.edit().putBoolean("reading", reading).apply() }
                // Aus dem Tresor kommt nichts heraus, ohne dass man es ausdrücklich wiederherstellt.
                if (source.vault == null) Action(R.drawable.print, "PDF, print") { print(context, source.name.substringBeforeLast('.'), paper) }
                source.file?.let { f ->
                    Action(R.drawable.share, "Share") { context.startActivity(shareIntent(context, listOf(f))) }
                    Action(R.drawable.edit, "Edit with") { editWith(context, f) }
                }
            }
        },
    ) { insets ->
        Column(Modifier.padding(insets).consumeWindowInsets(insets).fillMaxSize().imePadding()) {
            val failure = result?.exceptionOrNull()
            when {
                failure != null -> Hint(failure.message.orEmpty())
                doc == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                paper == null -> Hint("Android's WebView is missing or switched off. Without it Word files can't be shown.")
                else -> {
                    doc.note?.let { Text(it, Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                    AndroidView({ paper }, Modifier.fillMaxSize().clipToBounds().background(colors.surfaceVariant))
                }
            }
        }
    }
}

/** Androids Druckansicht. Dort lässt sich das Dokument auch als PDF speichern. */
private fun print(context: Context, name: String, paper: Paper) {
    val d = paper.doc
    // Maße in Tausendstel Zoll
    val size = PrintAttributes.MediaSize("word", "Document", d.width * 1000 / 72, d.height * 1000 / 72)
    runCatching {
        (context as Activity).getSystemService(PrintManager::class.java)
            .print(name, paper.createPrintDocumentAdapter(name), PrintAttributes.Builder().setMediaSize(if (d.width in 590..600) PrintAttributes.MediaSize.ISO_A4 else size).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build())
    }.onFailure { toast(context, "Printing is not available on this phone") }
}

/** Bearbeiten kann eine andere App, zum Beispiel Collabora Office. Sie darf in die Datei schreiben. */
private fun editWith(context: Context, file: File) {
    val uri: Uri = shareUri(context, file)
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    val own = ComponentName(context.packageName, "com.xaytag.app.OpenDocument")
    if (context.packageManager.queryIntentActivities(i, 0).none { it.activityInfo.packageName != context.packageName }) return toast(context, "No app for editing Word files is installed")
    context.startActivity(Intent.createChooser(i, "Edit with").putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(own)))
}
