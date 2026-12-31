package com.xaytag.app.core

enum class Kind { FOLDER, IMAGE, VIDEO, AUDIO, PDF, WORD, MARKDOWN, TEXT, ZIP, APK, OTHER }

private val IMAGE = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bmp", "dng")
private val VIDEO = setOf("mp4", "mkv", "webm", "mov", "3gp", "avi", "m4v")
private val AUDIO = setOf("mp3", "m4a", "ogg", "opus", "flac", "wav", "aac")
private val TEXT = setOf(
    "txt", "log", "json", "xml", "yml", "yaml", "toml", "ini", "conf", "cfg", "env", "csv", "tsv", "sh", "py", "kt",
    "kts", "java", "js", "ts", "css", "html", "htm", "c", "h", "cpp", "ino", "sql", "properties", "gradle", "srt", "gcode",
)

fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

fun kindOf(name: String): Kind = when (extension(name)) {
    in IMAGE -> Kind.IMAGE
    in VIDEO -> Kind.VIDEO
    in AUDIO -> Kind.AUDIO
    "pdf" -> Kind.PDF
    "docx", "docm", "dotx", "dotm", "doc", "dot" -> Kind.WORD
    "md", "markdown" -> Kind.MARKDOWN
    in TEXT -> Kind.TEXT
    "zip" -> Kind.ZIP
    "apk" -> Kind.APK
    else -> Kind.OTHER
}

fun kindOfMime(mime: String?, name: String): Kind {
    val byName = kindOf(name)
    return when {
        mime == null || mime == "application/octet-stream" -> byName
        mime.startsWith("image/") -> Kind.IMAGE
        mime.startsWith("video/") -> Kind.VIDEO
        mime.startsWith("audio/") || mime == "application/ogg" -> Kind.AUDIO
        mime == "application/vnd.android.package-archive" -> Kind.APK
        mime == "application/pdf" -> Kind.PDF
        mime == "application/msword" || mime.startsWith("application/vnd.openxmlformats-officedocument.wordprocessingml") || mime.startsWith("application/vnd.ms-word") -> Kind.WORD
        mime == "text/markdown" || mime == "text/x-markdown" -> Kind.MARKDOWN
        byName == Kind.MARKDOWN -> Kind.MARKDOWN
        mime.startsWith("text/") || mime in setOf("application/json", "application/xml", "application/x-yaml") -> Kind.TEXT
        else -> byName
    }
}
