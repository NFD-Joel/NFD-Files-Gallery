package com.xaytag.app.core

/** EXIF-Ausrichtung nach einer Drehung um [quarterTurns] mal 90 Grad im Uhrzeigersinn. */
fun rotatedOrientation(orientation: Int, quarterTurns: Int): Int {
    val normal = listOf(1, 6, 3, 8)
    val mirrored = listOf(2, 7, 4, 5)
    val ring = if (orientation in mirrored) mirrored else normal
    val start = ring.indexOf(orientation).coerceAtLeast(0)
    return ring[Math.floorMod(start + quarterTurns, 4)]
}
