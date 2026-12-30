package com.kenjigames.ivids.livetv

import java.io.File

class DesktopGuideFile(private val file: File) {
    /** Opens a local JSON guide or streams an M3U through the shared parser. */
    fun read(): LiveGuide = if (file.extension.equals("json", true)) LiveGuide.fromJson(file.readText())
        else file.useLines { LiveGuide(M3uReader().read(it)) }
}
