package com.xaytag.app.viewer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xaytag.app.core.ApkState
import com.xaytag.app.core.apkState
import com.xaytag.app.core.formatSize
import com.xaytag.app.data.shareUri
import com.xaytag.app.ui.Header
import com.xaytag.app.ui.Hint
import com.xaytag.app.ui.toast
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Permission(val label: String, val name: String, val sensitive: Boolean)

private data class ApkInfo(
    val label: String,
    val icon: ImageBitmap?,
    val id: String,
    val version: String,
    val installed: String?,
    val state: ApkState,
    val android: String,
    val tooNew: Boolean,
    val permissions: List<Permission>,
    val certificate: String?,
)

private fun certificates(info: PackageInfo): Set<String> {
    val signing = info.signingInfo ?: return emptySet()
    // Bei gewechseltem Schlüssel zählt die ganze Reihe früherer Schlüssel.
    val all = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
    return all.orEmpty().mapTo(LinkedHashSet()) { s ->
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

private fun read(context: Context, file: File): ApkInfo? {
    val pm = context.packageManager
    val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES
    val info = pm.getPackageArchiveInfo(file.path, flags) ?: return null
    val app = info.applicationInfo ?: return null
    app.sourceDir = file.path
    app.publicSourceDir = file.path
    val installed = runCatching { pm.getPackageInfo(info.packageName, PackageManager.GET_SIGNING_CERTIFICATES) }.getOrNull()
    val certs = certificates(info)
    val permissions = info.requestedPermissions.orEmpty().filterNot { it.startsWith(info.packageName + ".") }.distinct().map { name ->
        val known = runCatching { pm.getPermissionInfo(name, 0) }.getOrNull()
        Permission(
            known?.loadLabel(pm)?.toString()?.takeIf { it != name }?.replaceFirstChar { it.uppercase() } ?: name.substringAfterLast('.'),
            name, known?.protection == PermissionInfo.PROTECTION_DANGEROUS || name in SPECIAL,
        )
    }.sortedWith(compareByDescending<Permission> { it.sensitive }.thenBy { it.label })
    return ApkInfo(
        app.loadLabel(pm).toString(), runCatching { app.loadIcon(pm).toBitmap(192, 192).asImageBitmap() }.getOrNull(), info.packageName,
        "${info.versionName ?: "?"} (${info.longVersionCode})", installed?.let { "${it.versionName ?: "?"} (${it.longVersionCode})" },
        apkState(info.longVersionCode, certs, installed?.longVersionCode, installed?.let(::certificates).orEmpty()),
        "Android API ${app.minSdkVersion} or later, built for ${app.targetSdkVersion}", app.minSdkVersion > android.os.Build.VERSION.SDK_INT,
        permissions, certs.lastOrNull(),
    )
}

/** Besonders weitreichend, auch wenn Android sie nicht als "gefährlich" führt. */
private val SPECIAL = listOf(
    "MANAGE_EXTERNAL_STORAGE", "REQUEST_INSTALL_PACKAGES", "SYSTEM_ALERT_WINDOW", "QUERY_ALL_PACKAGES", "WRITE_SETTINGS",
    "PACKAGE_USAGE_STATS", "BIND_ACCESSIBILITY_SERVICE", "INTERNET",
).map { "android.permission.$it" }.toSet()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApkViewer(source: Source, close: () -> Unit) {
    val context = LocalContext.current
    val file = source.file
    var again by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { again++ }
    val result by produceState<Result<ApkInfo?>?>(null, file, again) {
        value = withContext(Dispatchers.IO) { runCatching { file?.let { read(context, it) } } }
    }
    fun install() {
        if (file == null) return
        if (!context.packageManager.canRequestPackageInstalls()) {
            toast(context, "Allow installing for NFD Files, then go back and tap Install again")
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            return
        }
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(shareUri(context, file), "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }.onFailure { toast(context, "Android's installer could not be opened") }
    }
    val info = result?.getOrNull()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { insets ->
        Box(Modifier.padding(insets).fillMaxSize()) {
            when {
                result == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                info == null -> Hint("This is not a complete APK. It may be damaged or only part of a split app.")
                else -> SelectionContainer {
                    LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                info.icon?.let { Image(it, null, Modifier.size(64.dp)) }
                                Column(Modifier.padding(start = 16.dp)) {
                                    Text(info.label, style = MaterialTheme.typography.headlineSmall)
                                    Text(info.id, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        item { StateCard(info) }
                        item {
                            Button(
                                ::install, Modifier.fillMaxWidth().padding(16.dp), enabled = !info.tooNew && info.state != ApkState.OTHER_KEY,
                            ) {
                                Text(
                                    when (info.state) {
                                        ApkState.UPDATE -> "Update"
                                        ApkState.SAME -> "Install again"
                                        else -> "Install"
                                    },
                                )
                            }
                        }
                        val facts = listOfNotNull(
                            "Version" to info.version, info.installed?.let { "Installed version" to it }, "Requires" to info.android,
                            "Size" to formatSize(file?.length() ?: 0),
                        )
                        items(facts) { (k, v) -> Fact(k, v) }
                        item { Header(if (info.permissions.isEmpty()) "No permissions" else "Permissions") }
                        items(info.permissions, key = { it.name }) {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                                Text(it.label, color = if (it.sensitive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                                Text(it.name.removePrefix("android.permission."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        info.certificate?.let {
                            item { Header("Signature (SHA-256)") }
                            item { Text(it, Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Fact(name: String, value: String) = Column(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
    Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    Text(value)
}

@Composable
private fun StateCard(info: ApkInfo) {
    val (text, bad) = when {
        info.tooNew -> "This app needs a newer Android version." to true
        info.state == ApkState.OTHER_KEY ->
            "Signed with a different key than the installed app. Android won't install it over the old one. If you expected an update, this file may not be from the same developer." to true
        info.state == ApkState.OLDER -> "Older than the installed version. Android normally refuses this." to true
        info.state == ApkState.UPDATE -> "Update for the installed app, signed with the same key." to false
        info.state == ApkState.SAME -> "This version is already installed." to false
        else -> "No installed version found. Only install apps from sources you trust." to false
    }
    val colors = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(if (bad) colors.errorContainer else colors.surfaceVariant, if (bad) colors.onErrorContainer else colors.onSurfaceVariant),
    ) { Text(text, Modifier.padding(16.dp)) }
}
