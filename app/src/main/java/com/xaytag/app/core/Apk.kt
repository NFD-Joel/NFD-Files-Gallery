package com.xaytag.app.core

enum class ApkState { NEW, UPDATE, SAME, OLDER, OTHER_KEY }

/** Vergleicht eine APK mit der installierten Version. Zertifikate als SHA-256, bei Schlüsselwechsel mit allen früheren. */
fun apkState(version: Long, certs: Set<String>, installed: Long?, installedCerts: Set<String>): ApkState = when {
    installed == null -> ApkState.NEW
    certs.isNotEmpty() && installedCerts.isNotEmpty() && certs.none { it in installedCerts } -> ApkState.OTHER_KEY
    version > installed -> ApkState.UPDATE
    version == installed -> ApkState.SAME
    else -> ApkState.OLDER
}
