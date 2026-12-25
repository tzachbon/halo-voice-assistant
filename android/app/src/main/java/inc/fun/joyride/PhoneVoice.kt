package inc.`fun`.joyride

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * The files of the voice that runs on the phone. Android downloads them once, over Wi-Fi. Nothing is sent anywhere after that.
 * Only a file that is exactly the one that was tested is moved into Halo's own storage, and only from there it is ever loaded.
 */
internal class PhoneVoice(private val context: Context) {
    enum class State { MISSING, WAITING, LOADING, CHECKING, FAILED, READY }

    /** [name] is also the file's name on the phone. [address] names one fixed version, so a changed file on the server is never used. */
    internal class Part(val name: String, val size: Long, val sha256: String, val address: String)

    private val store = context.getSharedPreferences("phone_voice", Context.MODE_PRIVATE)
    private val downloads = context.getSystemService(DownloadManager::class.java)!!
    private val folder = File(context.noBackupFilesDir, "voice")
    private val arriving get() = context.getExternalFilesDir("voice")

    fun path(name: String): String = File(folder, name).path

    /** False again when an update of Halo needs other files. */
    val ready get() = store.getInt("checked", 0) == VERSION && PARTS.all { File(folder, it.name).length() == it.size }

    /** What the download is doing, and how much of it is there from 0 to 100. */
    fun state(): Pair<State, Int> {
        if (ready) return State.READY to 100
        val ids = store.getString("downloads", null)?.split(',')?.map(String::toLong)
            ?: return (if (store.getBoolean("failed", false)) State.FAILED else State.MISSING) to 0
        val rows = mutableListOf<Int>()
        var bytes = 0L
        downloads.query(DownloadManager.Query().setFilterById(*ids.toLongArray())).use { row ->
            while (row.moveToNext()) {
                rows.add(row.getInt(row.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)))
                bytes += row.getLong(row.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)).coerceAtLeast(0)
            }
        }
        return together(rows, ids.size) to (bytes * 100 / SIZE).toInt().coerceIn(0, 100)
    }

    fun download() {
        remove()
        val started = mutableListOf<Long>()
        // Android can have no storage for the files, or its downloads can be turned off.
        val all = try {
            for (part in PARTS) started.add(downloads.enqueue(DownloadManager.Request(Uri.parse(part.address)).setTitle(context.getString(R.string.own_voice_download_title))
                .setAllowedOverMetered(false).setAllowedOverRoaming(false).setDestinationInExternalFilesDir(context, "voice", part.name)))
            true
        } catch (_: RuntimeException) { false }
        if (!all && started.isNotEmpty()) downloads.remove(*started.toLongArray())
        // Not in the background: Halo can be closed right after this, and would then not know its own downloads.
        store.edit().apply { if (all) putString("downloads", started.joinToString(",")) else putBoolean("failed", true) }.commit()
    }

    /** Reads every file, so not for the main thread. */
    fun check(): Boolean = synchronized(lock) {
        if (ready) return true
        val same = runCatching { folder.mkdirs(); PARTS.all(::take) }.getOrDefault(false)
        remove(keep = same)
        store.edit().apply { if (same) putInt("checked", VERSION) else putBoolean("failed", true) }.commit()
        same
    }

    /** Copies a file that arrived, and says whether the copy is the right one. */
    private fun take(part: Part): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val from = File(arriving, part.name)
        if (from.length() != part.size) return false
        from.inputStream().use { input ->
            File(folder, part.name).outputStream().use { output ->
                val some = ByteArray(1 shl 18)
                while (true) {
                    val n = input.read(some)
                    if (n < 0) break
                    digest.update(some, 0, n)
                    output.write(some, 0, n)
                }
            }
        }
        // Each file is there twice only for a moment.
        from.delete()
        return digest.digest().joinToString("") { "%02x".format(it) } == part.sha256
    }

    /** Also stops a download. */
    fun remove(keep: Boolean = false) {
        store.getString("downloads", null)?.split(',')?.map(String::toLong)?.let { downloads.remove(*it.toLongArray()) }
        store.edit().clear().commit()
        arriving?.deleteRecursively()
        if (!keep) folder.deleteRecursively()
    }

    companion object {
        private val lock = Any()
        private const val HUB = "https://huggingface.co"
        private const val LANGUAGE = "$HUB/csukuangfj/sherpa-onnx-whisper-tiny/resolve/65176e2deb88badc814a94058666cadccc29b61c"
        // The files are the ones in k2-fsa's own release, which is a .tar.bz2 that Android can't open.
        private const val ENGLISH = "$HUB/punitd/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8/resolve/66a4fa70643dc7ce25c9b38b2f87e1b35ddad33d"
        private const val HEBREW = "$HUB/ivrit-ai/zipformer2-66m-streaming-he/resolve/ee769a2a13b887f91572eec349458bfb0fe79e7a/sherpa-onnx"

        val PARTS = listOf(
            Part("speech.onnx", 2_313_101, "6b99cbfd39246b6706f98ec13c7c50c6b299181f2474fa05cbc8046acc274396", "$HUB/csukuangfj/vad/resolve/fba88cd2e921609e7675c3aaf51e0b9b295da4bc/silero_vad_v5.onnx"),
            Part("language-encoder.onnx", 12_937_772, "d24fb083ae3b1041fc24e97971d60e280c9342201fbb67b0ab428a8b4a51a434", "$LANGUAGE/tiny-encoder.int8.onnx"),
            Part("language-decoder.onnx", 89_855_401, "d2fece8dd42771f1df975c6c0445770d0c292bf7547c2cae04a6c0cc57540925", "$LANGUAGE/tiny-decoder.int8.onnx"),
            Part("en-encoder.onnx", 131_113_202, "0f35509ddeb9b39002fb077d979a9fe74f06eb0bc4dd5c34f512f82e5111d657", "$ENGLISH/encoder.int8.onnx"),
            Part("en-decoder.onnx", 3_955_863, "f7c331c5504c2e593c76ed22b728e3f554af6c4a383dde862e719ced08b1da19", "$ENGLISH/decoder.int8.onnx"),
            Part("en-joiner.onnx", 1_411_403, "bf7dff69e9f2cdbe9943d70da358f38b361c115ba0105bae7e908e0d6ec782f6", "$ENGLISH/joiner.int8.onnx"),
            Part("en-tokens.txt", 9_953, "450e56bd2f036fe5b6aa821865838cc5aa9d8b0106134ce9a9ba0664abe6cd10", "$ENGLISH/tokens.txt"),
            Part("he-encoder.onnx", 70_478_964, "6c6febcb74a09435315a1d872a6539f6e7fc2c333533f14c74edc0e85c49ffcd", "$HEBREW/encoder.int8.onnx"),
            Part("he-decoder.onnx", 1_049_105, "feb03e7c8aa761593a9284a6fa1e91259be3702de75f630062256c1a59c5a906", "$HEBREW/decoder.int8.onnx"),
            Part("he-joiner.onnx", 771_805, "1d2c6d8e6dabc5eb52de52e95718e9bdfbffbfe7ead3808fb5ffd74e83bd9cae", "$HEBREW/joiner.int8.onnx"),
            Part("he-tokens.txt", 17_086, "e4ebb5e72a6aeef47437a55fa2308ebbedb7c51c557de7a89bf965c23ea9af4a", "$HEBREW/tokens.txt"))
        val SIZE = PARTS.sumOf { it.size }
        private val VERSION = PARTS.joinToString { it.sha256 }.hashCode()

        // It needs well under 1 GB while a session runs. A phone with less than 6 GB would close the user's other apps for it.
        private const val MEMORY = 5_000_000_000L
        private const val FREE = 900_000_000L

        /** What [count] downloads are doing together, given the status of those that Android still knows. */
        fun together(rows: List<Int>, count: Int) = when {
            rows.size < count || DownloadManager.STATUS_FAILED in rows -> State.FAILED
            rows.all { it == DownloadManager.STATUS_SUCCESSFUL } -> State.CHECKING
            DownloadManager.STATUS_RUNNING in rows -> State.LOADING
            else -> State.WAITING
        }

        private fun memory(context: Context) = ActivityManager.MemoryInfo()
            .also { context.getSystemService(ActivityManager::class.java)!!.getMemoryInfo(it) }
        /** Whether this phone can run it at all. */
        fun fits(context: Context) = "arm64-v8a" in Build.SUPPORTED_ABIS && memory(context).totalMem >= MEMORY
        /** Whether there is room right now. Without this, Android could close Halo while it loads. */
        fun room(context: Context) = memory(context).run { !lowMemory && availMem - threshold >= FREE }
    }
}
