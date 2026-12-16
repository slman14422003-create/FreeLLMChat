package com.freellm.chat.data.local

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream

object TarExtract {
    fun stripFirst(name: String): String? {
        val parts = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.size < 2) return null
        if (parts.any { it == ".." }) return null
        return parts.drop(1).joinToString("/")
    }

    fun bz2(archive: File, dest: File, alive: () -> Boolean = { true }): Boolean {
        dest.deleteRecursively()
        dest.mkdirs()
        val root = dest.canonicalPath + File.separator
        TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive), 64 * 1024))).use { tar ->
            while (true) {
                if (!alive()) return false
                val entry = tar.nextEntry ?: break
                val rel = stripFirst(entry.name) ?: continue
                val out = File(dest, rel)
                if (!out.canonicalPath.startsWith(root)) return false
                if (entry.isDirectory) {
                    out.mkdirs()
                } else if (entry.isFile) {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { tar.copyTo(it) }
                }
            }
        }
        return true
    }
}
