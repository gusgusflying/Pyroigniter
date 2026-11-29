package com.gus.pyroigniter.desktop

import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Native open/save dialogs. */
object FileDialogs {
    var owner: Frame? = null

    fun open(title: String, extensions: List<String>, multiple: Boolean = false): List<File> {
        val d = FileDialog(owner, title, FileDialog.LOAD)
        d.isMultipleMode = multiple
        d.setFilenameFilter { _, name -> extensions.isEmpty() || extensions.any { name.lowercase().endsWith(".$it") } }
        if (System.getProperty("os.name").lowercase().contains("win") && extensions.isNotEmpty())
            d.file = extensions.joinToString(";") { "*.$it" }
        d.isVisible = true
        return d.files?.toList().orEmpty()
    }

    fun save(title: String, defaultName: String, extension: String): File? {
        val d = FileDialog(owner, title, FileDialog.SAVE)
        d.file = defaultName
        d.isVisible = true
        val name = d.file ?: return null
        val f = File(d.directory, name)
        return if (f.name.lowercase().endsWith(".$extension")) f else File(f.parentFile, f.name + ".$extension")
    }

    fun safeFileName(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "show" }
}
