package com.frequncer.app

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The 6 sound categories, in pad / sequencer row order (0..4 match the C++ drum kit).
 * [folder] is where saved sounds go; each has its own colour.
 */
enum class DrumType(val label: String, val folder: String, val color: Long) {
    KICK("Kick", "Kick", 0xFFE5534B),
    SNARE("Snare", "Snare", 0xFFF0A13C),
    HIHAT("Hat", "HiHat", 0xFFE6D84A),
    CRASH("Crash", "Crash", 0xFF56C2D6),
    TOM("Tom", "Tom", 0xFFB07CE8),
    OTHER("Other", "Other", 0xFF5BBF6A);

    companion object {
        /** The order to show them in. */
        val SHOWN = listOf(KICK, SNARE, HIHAT, TOM, CRASH, OTHER)
    }
}

/** A sound in the kit: samples to play, and the file it came from (null = not saved yet). */
class KitSound(val name: String, val samples: FloatArray, val sampleRate: Int, val file: File? = null)

/** A saved kit: one sound file per drum (null = empty), with the pattern and tempo it was saved with. */
/** [seq]: the full sequencer settings as JSON text (lanes and steps), or null in older kits. */
class SavedKit(val file: File, val name: String, val sounds: List<File?>, val rows: IntArray, val bpm: Float, val seq: String? = null)

/**
 * "My sounds": hits the user picked, saved as WAV files in one folder per drum type, and
 * saved kits. Everything lives in the app's own storage (no permissions needed).
 * Exports (MIDI and audio loops) go to Music/Frequncer, where other apps can find them.
 */
class SoundLibrary(private val context: Context) {
    private val root = File(context.getExternalFilesDir(null) ?: context.filesDir, "Sounds")
    private val kitsDir = File(context.filesDir, "kits")

    fun folder(type: DrumType) = File(root, type.folder).apply { mkdirs() }

    fun sounds(type: DrumType): List<File> =
        folder(type).listFiles { f -> f.extension.equals("wav", true) }.orEmpty().sortedBy { it.name }

    /** Saves [samples] as the next "Kick 7.wav" (etc.) in that drum's folder. */
    fun save(type: DrumType, samples: FloatArray, sampleRate: Int): File {
        val dir = folder(type)
        var n = sounds(type).size + 1
        var file: File
        do {
            file = File(dir, "${type.label} $n.wav")
            n++
        } while (file.exists())
        file.writeBytes(NativeAudio.encodeWav(samples, sampleRate))
        return file
    }

    /** Moves a saved sound to another drum's folder (as the next "Snare 5" etc.). */
    fun move(file: File, type: DrumType): File {
        if (file.parentFile == folder(type)) return file
        val dir = folder(type)
        var n = sounds(type).size + 1
        var target: File
        do {
            target = File(dir, "${type.label} $n.wav")
            n++
        } while (target.exists())
        if (!file.renameTo(target)) {
            file.copyTo(target)
            file.delete()
        }
        setStars(target, stars(file))
        setStars(file, 0)
        return target
    }

    // Stars (0..5) rate each sound; kept by its place in my sounds.
    private val ratings = context.getSharedPreferences("stars", Context.MODE_PRIVATE)
    private fun key(file: File) = "${file.parentFile?.name}/${file.name}"
    fun stars(file: File): Int = ratings.getInt(key(file), 0)
    fun setStars(file: File, n: Int) {
        if (n <= 0) ratings.edit().remove(key(file)).apply() else ratings.edit().putInt(key(file), n.coerceAtMost(5)).apply()
    }

    fun load(file: File): KitSound {
        val s = AudioDecoder.decodeFile(file)
        return KitSound(file.nameWithoutExtension, s.samples, s.sampleRate, file)
    }

    fun delete(file: File): Boolean {
        setStars(file, 0)
        return file.delete()
    }

    // ---- Built-in drums (Drums section of Sounds) ----

    private val builtinRoot = File(root, "Kits")
    private val builtinPrefs = context.getSharedPreferences("builtin", Context.MODE_PRIVATE)
    /** Goes up when the built-in drums are ready or one is deleted (the page reads it). */
    var builtinVersion by androidx.compose.runtime.mutableIntStateOf(0)
    /** 0..1 while the built-in drums are being made, else -1. */
    var builtinProgress by androidx.compose.runtime.mutableFloatStateOf(-1f)

    fun builtinFolder(kit: String, t: DrumType) = File(File(builtinRoot, kit), t.folder)

    fun builtin(kit: String, t: DrumType): List<File> =
        builtinFolder(kit, t).listFiles { f -> f.extension.equals("wav", true) }.orEmpty()
            .sortedBy { it.nameWithoutExtension.substringAfterLast(' ').toIntOrNull() ?: 0 }

    fun isBuiltin(file: File): Boolean = file.absolutePath.startsWith(builtinRoot.absolutePath + File.separator)

    /** Makes the built-in drums that are not there yet (once per [BuiltinKits.VERSION]); skips deleted ones. */
    fun makeBuiltins() {
        if (builtinPrefs.getInt("made", 0) >= BuiltinKits.VERSION) return
        val deleted = builtinPrefs.getStringSet("deleted", emptySet()).orEmpty()
        val total = BuiltinKits.KITS.size * DrumType.entries.size * BuiltinKits.PER_TYPE
        var done = 0
        builtinProgress = 0f
        try {
            BuiltinKits.KITS.forEachIndexed { k, kit ->
                for (t in DrumType.entries) {
                    val dir = builtinFolder(kit, t).apply { mkdirs() }
                    for (v in 0 until BuiltinKits.PER_TYPE) {
                        val f = File(dir, "$kit ${t.label} ${v + 1}.wav")
                        if (!f.exists() && "$kit/${t.folder}/${f.name}" !in deleted) {
                            f.writeBytes(NativeAudio.encodeWav(BuiltinKits.sound(k, t, v), BuiltinKits.RATE))
                        }
                        done++
                        builtinProgress = done.toFloat() / total
                    }
                }
            }
            builtinPrefs.edit().putInt("made", BuiltinKits.VERSION).apply()
        } finally {
            builtinProgress = -1f
            builtinVersion++
        }
    }

    /** Deletes a built-in drum for good (it is not made again). */
    fun deleteBuiltin(file: File): Boolean {
        val key = "${file.parentFile?.parentFile?.name}/${file.parentFile?.name}/${file.name}"
        val deleted = builtinPrefs.getStringSet("deleted", emptySet()).orEmpty() + key
        builtinPrefs.edit().putStringSet("deleted", deleted).apply()
        setStars(file, 0)
        return file.delete().also { builtinVersion++ }
    }

    /** Copies a built-in drum into my sounds (its drum's folder). */
    fun copyToMine(file: File, t: DrumType): File {
        val s = load(file)
        return save(t, s.samples, s.sampleRate)
    }

    /**
     * All my sounds as one sample pack: a zip with a folder per category, saved to the
     * phone's Download/Frequncer folder. Returns where it went. Throws if there are none.
     */
    fun exportPack(name: String): String {
        val bytes = java.io.ByteArrayOutputStream()
        var count = 0
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            for (t in DrumType.SHOWN) {
                for (f in sounds(t)) {
                    zip.putNextEntry(java.util.zip.ZipEntry("$name/${t.label}/${f.name}"))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    count++
                }
            }
        }
        if (count == 0) throw IllegalStateException("My sounds is empty")
        return export("$name.zip", "application/zip", bytes.toByteArray()) + " ($count sounds)"
    }

    // ---- Kits ----

    fun kits(): List<SavedKit> =
        kitsDir.listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }.mapNotNull { f ->
            runCatching {
                val o = JSONObject(f.readText())
                val paths = o.getJSONArray("sounds")
                val rows = o.getJSONArray("rows")
                SavedKit(
                    f,
                    o.getString("name"),
                    List(DrumType.entries.size) { i ->
                        paths.optString(i, "").takeIf { it.isNotEmpty() }?.let { File(it) }
                    },
                    IntArray(DrumType.entries.size) { i -> rows.optInt(i, 0) },
                    o.optDouble("bpm", 120.0).toFloat(),
                    o.optJSONObject("seq")?.toString(),
                )
            }.getOrNull()
        }

    /** Saves the kit as "Kit N". Sounds that aren't files yet are saved to my sounds first. */
    fun saveKit(kit: List<KitSound?>, rows: IntArray, bpm: Float, seq: String? = null): SavedKit {
        kitsDir.mkdirs()
        val files = kit.mapIndexed { i, s ->
            s?.let { it.file ?: save(DrumType.entries[i], it.samples, it.sampleRate) }
        }
        var n = kits().size + 1
        var file: File
        do {
            file = File(kitsDir, "kit_%03d.json".format(n))
            n++
        } while (file.exists())
        val name = "Kit ${n - 1}"
        val o = JSONObject()
            .put("name", name)
            .put("sounds", JSONArray(files.map { it?.absolutePath ?: "" }))
            .put("rows", JSONArray(rows.toList()))
            .put("bpm", bpm.toDouble())
        seq?.let { o.put("seq", JSONObject(it)) }
        file.writeText(o.toString())
        return SavedKit(file, name, files, rows, bpm, seq)
    }

    // ---- Exports ----

    /**
     * For the next [export] calls (Export page save menu): the name to use instead of the
     * suggested one (its extension is kept), and a folder the user picked (null = Music/Frequncer).
     */
    class Plan(val name: String?, val folder: android.net.Uri?)
    @Volatile var plan: Plan? = null

    /** Writes [bytes] to Music/Frequncer/[fileName] and returns where it went, for the user. */
    fun export(fileName: String, mime: String, bytes: ByteArray): String {
        val p = plan
        val chosen = p?.name?.let { cleanName(it) }?.takeIf { it.isNotBlank() }
        val name = if (chosen != null) chosen + "." + fileName.substringAfterLast('.', "") else fileName
        p?.folder?.let { tree ->
            // The folder the user picked; if it can't be written (removed, no access), the default.
            runCatching {
                val resolver = context.contentResolver
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val doc = DocumentsContract.createDocument(resolver, parent, mime, name) ?: error("no file")
                resolver.openOutputStream(doc)!!.use { it.write(bytes) }
                return "${folderLabel(tree)}/$name"
            }
        }
        return exportDefault(name, mime, bytes)
    }

    private fun exportDefault(fileName: String, mime: String, bytes: ByteArray): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            fun write(collection: android.net.Uri, dir: String): String? {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/Frequncer")
                }
                val uri = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return null
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return null
                return "$dir/Frequncer/$fileName"
            }
            // Music/Frequncer; if the phone won't take this file type there, Download/Frequncer.
            return write(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_MUSIC)
                ?: write(MediaStore.Downloads.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_DOWNLOADS)
                ?: throw IllegalStateException("Could not save $fileName")
        }
        // Android 9 and older: the app's own Music folder (no storage permission needed).
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Frequncer").apply { mkdirs() }
        File(dir, fileName).writeBytes(bytes)
        return "${dir.absolutePath}/$fileName"
    }

    companion object {
        /** A name that every file system takes. */
        fun cleanName(s: String): String = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(120)

        /** A picked folder as the user knows it, e.g. "Music/Beats". */
        fun folderLabel(tree: android.net.Uri): String =
            runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifEmpty { "Phone" } }.getOrDefault("Chosen folder")
    }
}
