package uk.co.dbak91.fastfiles

import android.os.StatFs
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class SortMode(val key: String, val label: String) {
    NAME_ASC("name_asc", "Name (A–Z)"),
    NAME_DESC("name_desc", "Name (Z–A)"),
    DATE_DESC("date_desc", "Date (Newest first)"),
    DATE_ASC("date_asc", "Date (Oldest first)"),
    SIZE_DESC("size_desc", "Size (Largest first)"),
    SIZE_ASC("size_asc", "Size (Smallest first)");

    companion object {
        fun fromKey(k: String?): SortMode = entries.firstOrNull { it.key == k } ?: NAME_ASC
    }
}

enum class FileCategory(val title: String) {
    DOWNLOADS("Downloads"),
    VIDEOS("Videos"),
    IMAGES("Images"),
    AUDIO("Audio"),
    DOCUMENTS("Documents"),
    APKS("APKs")
}

enum class ClipOp { NONE, COPY, MOVE }

data class FileRow(
    val file: File,
    val name: String,
    val isDir: Boolean,
    val sizeBytes: Long,
    val childCount: Int,
    val lastModified: Long,
    val ext: String
)

data class CategorySummary(val count: Int, val totalBytes: Long)
data class StorageStats(val totalBytes: Long, val freeBytes: Long) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0L)
    val usedPercent: Int get() = if (totalBytes > 0) ((usedBytes * 100.0) / totalBytes).toInt() else 0
}

object FileOps {
    private val pinnedRoot = setOf("DCIM", "Documents", "Download")
    val imageExts = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp")
    val videoExts = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v")
    val audioExts = setOf("mp3", "wav", "ogg", "flac", "m4a", "aac", "opus", "wma")
    val docExts = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "json", "xml", "rtf", "epub")
    val inlineTextExts = setOf("txt", "log", "md", "json", "xml", "csv", "ini", "cfg", "conf", "cs", "java", "kt", "py", "js", "ts", "html", "css", "sh", "ps1", "yaml", "yml")

    private val dateFmt = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())

    fun formatDate(millis: Long): String = synchronized(dateFmt) { dateFmt.format(Date(millis)) }

    fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun formatRelativeTime(millis: Long): String {
        val diffMin = (System.currentTimeMillis() - millis) / 60_000L
        return when {
            diffMin < 1 -> "Just now"
            diffMin < 60 -> "$diffMin min ago"
            diffMin < 1440 -> "${diffMin / 60} hr ago"
            diffMin < 10080 -> "${diffMin / 1440}d ago"
            else -> formatDate(millis)
        }
    }

    fun storageStats(path: File): StorageStats {
        return try {
            val sf = StatFs(path.absolutePath)
            StorageStats(sf.totalBytes, sf.availableBytes)
        } catch (_: Throwable) {
            StorageStats(0L, 0L)
        }
    }

    fun listDirectory(
        dir: File,
        showHidden: Boolean,
        sortMode: SortMode,
        filter: String = "",
        pinCommonFolders: Boolean = false
    ): List<FileRow> {
        val raw = dir.listFiles() ?: return emptyList()
        val fTrim = filter.trim()
        val list = ArrayList<FileRow>(raw.size)

        for (f in raw) {
            val n = f.name
            if (!showHidden && n.startsWith(".")) continue
            if (fTrim.isNotEmpty() && !n.contains(fTrim, ignoreCase = true)) continue
            val isDir = f.isDirectory
            val count = if (isDir) (f.list()?.size ?: 0) else 0
            val ext = if (isDir) "" else n.substringAfterLast('.', "").lowercase()
            list.add(FileRow(f, n, isDir, if (isDir) 0L else f.length(), count, f.lastModified(), ext))
        }

        val sorted = sortRows(list, sortMode)
        if (!pinCommonFolders || fTrim.isNotEmpty()) return sorted

        val pinned = sorted.filter { it.isDir && pinnedRoot.any { p -> p.equals(it.name, ignoreCase = true) } }
            .sortedBy { it.name.lowercase() }
        val rest = sorted.filterNot { it.isDir && pinnedRoot.any { p -> p.equals(it.name, ignoreCase = true) } }
        return pinned + rest
    }

    fun listCategory(root: File, category: FileCategory, sortMode: SortMode = SortMode.DATE_DESC, maxResults: Int = 500): List<FileRow> {
        if (category == FileCategory.DOWNLOADS) {
            return listDirectory(File(root, "Download"), showHidden = false, sortMode = sortMode)
        }
        val out = ArrayList<FileRow>()
        walkUserFiles(root) { f ->
            val ext = f.name.substringAfterLast('.', "").lowercase()
            val match = when (category) {
                FileCategory.VIDEOS -> ext in videoExts
                FileCategory.IMAGES -> ext in imageExts
                FileCategory.AUDIO -> ext in audioExts
                FileCategory.DOCUMENTS -> ext in docExts
                FileCategory.APKS -> ext == "apk"
                else -> false
            }
            if (match) {
                out.add(FileRow(f, f.name, false, f.length(), 0, f.lastModified(), ext))
            }
        }
        val sorted = sortRows(out, sortMode)
        return if (sorted.size > maxResults) sorted.subList(0, maxResults) else sorted
    }

    fun computeSummaries(root: File): Pair<Map<FileCategory, CategorySummary>, List<FileRow>> {
        val counts = IntArray(FileCategory.entries.size)
        val bytes = LongArray(FileCategory.entries.size)
        val recent = ArrayList<FileRow>()
        val dlPrefix = File(root, "Download").absolutePath + File.separator

        walkUserFiles(root) { f ->
            val len = f.length()
            val mod = f.lastModified()
            val ext = f.name.substringAfterLast('.', "").lowercase()
            if (f.absolutePath.startsWith(dlPrefix, ignoreCase = true)) {
                counts[FileCategory.DOWNLOADS.ordinal]++
                bytes[FileCategory.DOWNLOADS.ordinal] += len
            }
            val cat = when {
                ext in videoExts -> FileCategory.VIDEOS
                ext in imageExts -> FileCategory.IMAGES
                ext in audioExts -> FileCategory.AUDIO
                ext in docExts -> FileCategory.DOCUMENTS
                ext == "apk" -> FileCategory.APKS
                else -> null
            }
            if (cat != null) {
                counts[cat.ordinal]++
                bytes[cat.ordinal] += len
            }
            if (len > 0L) {
                recent.add(FileRow(f, f.name, false, len, 0, mod, ext))
            }
        }

        val map = FileCategory.entries.associateWith { CategorySummary(counts[it.ordinal], bytes[it.ordinal]) }
        recent.sortByDescending { it.lastModified }
        return map to recent.take(10)
    }

    fun searchRecursive(root: File, query: String, showHidden: Boolean, maxResults: Int = 200): List<FileRow> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val results = ArrayList<FileRow>()
        val queue = ArrayDeque<File>()
        queue.add(root)
        while (queue.isNotEmpty() && results.size < maxResults) {
            val cur = queue.removeFirst()
            val children = cur.listFiles() ?: continue
            for (f in children) {
                val n = f.name
                if (!showHidden && n.startsWith(".")) continue
                val isDir = f.isDirectory
                if (n.contains(q, ignoreCase = true)) {
                    val ext = if (isDir) "" else n.substringAfterLast('.', "").lowercase()
                    results.add(FileRow(f, n, isDir, if (isDir) 0L else f.length(), 0, f.lastModified(), ext))
                    if (results.size >= maxResults) break
                }
                if (isDir) queue.add(f)
            }
        }
        return sortRows(results, SortMode.NAME_ASC)
    }

    fun copyOrMove(sources: Collection<File>, destDir: File, op: ClipOp) {
        if (op == ClipOp.NONE) return
        destDir.mkdirs()
        for (src in sources) {
            val target = uniqueTarget(destDir, src.name)
            if (src.isDirectory) {
                val srcCanon = src.canonicalPath + File.separator
                val dstCanon = target.canonicalPath + File.separator
                if (dstCanon.startsWith(srcCanon)) throw IllegalArgumentException("Cannot copy/move folder into itself")
                if (op == ClipOp.MOVE && src.renameTo(target)) continue
                src.copyRecursively(target, overwrite = false)
                if (op == ClipOp.MOVE) src.deleteRecursively()
            } else if (src.isFile) {
                if (op == ClipOp.MOVE && src.renameTo(target)) continue
                src.copyTo(target, overwrite = false)
                if (op == ClipOp.MOVE) src.delete()
            }
        }
    }

    fun createZip(sources: Collection<File>, destDir: File, archiveName: String): File {
        val clean = archiveName.trim().let { if (it.endsWith(".zip", true)) it else "$it.zip" }
        val zipFile = uniqueTarget(destDir, clean)
        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            for (src in sources) {
                addToZip(zos, src, src.name)
            }
        }
        return zipFile
    }

    fun extractZip(zipFile: File, destDir: File): File {
        val outDir = uniqueTarget(destDir, zipFile.nameWithoutExtension)
        outDir.mkdirs()
        val outCanon = outDir.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            val buf = ByteArray(16 * 1024)
            while (entry != null) {
                val target = File(outDir, entry.name)
                if (!target.canonicalPath.startsWith(outCanon)) {
                    throw SecurityException("Blocked unsafe ZIP entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    FileOutputStream(target).use { fos ->
                        var n = zis.read(buf)
                        while (n > 0) {
                            fos.write(buf, 0, n)
                            n = zis.read(buf)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return outDir
    }

    private fun addToZip(zos: ZipOutputStream, file: File, entryPath: String) {
        if (file.isDirectory) {
            val kids = file.listFiles() ?: return
            for (child in kids) addToZip(zos, child, "$entryPath/${child.name}")
        } else if (file.isFile) {
            zos.putNextEntry(ZipEntry(entryPath))
            FileInputStream(file).use { it.copyTo(zos, 16 * 1024) }
            zos.closeEntry()
        }
    }

    private fun uniqueTarget(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val stem = candidate.nameWithoutExtension
        val ext = candidate.extension.let { if (it.isEmpty()) "" else ".$it" }
        var i = 1
        while (true) {
            candidate = File(dir, "$stem ($i)$ext")
            if (!candidate.exists()) return candidate
            i++
        }
    }

    private fun sortRows(rows: List<FileRow>, mode: SortMode): List<FileRow> = when (mode) {
        SortMode.NAME_ASC -> rows.sortedWith(compareByDescending<FileRow> { it.isDir }.thenBy { it.name.lowercase() })
        SortMode.NAME_DESC -> rows.sortedWith(compareByDescending<FileRow> { it.isDir }.thenByDescending { it.name.lowercase() })
        SortMode.DATE_DESC -> rows.sortedWith(compareByDescending<FileRow> { it.isDir }.thenByDescending { it.lastModified }.thenBy { it.name.lowercase() })
        SortMode.DATE_ASC -> rows.sortedWith(compareByDescending<FileRow> { it.isDir }.thenBy { it.lastModified }.thenBy { it.name.lowercase() })
        SortMode.SIZE_DESC -> rows.sortedWith(compareByDescending<FileRow> { it.isDir }.thenByDescending { it.sizeBytes }.thenBy { it.name.lowercase() })
        SortMode.SIZE_ASC -> rows.sortedWith(compareByDescending<FileRow> { it.isDir }.thenBy { it.sizeBytes }.thenBy { it.name.lowercase() })
    }

    private fun walkUserFiles(root: File, onFile: (File) -> Unit) {
        if (!root.exists()) return
        val queue = ArrayDeque<File>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val children = cur.listFiles() ?: continue
            for (f in children) {
                val n = f.name
                if (n.startsWith(".")) continue
                if (f.isDirectory) {
                    if (!n.equals("Android", ignoreCase = true)) queue.add(f)
                } else {
                    onFile(f)
                }
            }
        }
    }
}
