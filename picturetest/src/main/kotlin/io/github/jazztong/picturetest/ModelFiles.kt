package io.github.jazztong.picturetest

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The files of the model. They may not be passed on, so the phone fetches them from where they were published. */
class ModelFiles(private val folder: File) {
    private class Part(val name: String, val url: String, val size: Long, val sha256: String)

    val unet get() = File(folder, "unet_fp16.onnx")
    val encoder get() = File(folder, "vae_encoder_fp16.onnx")
    val decoder get() = File(folder, "vae_decoder_fp16.onnx")
    val photo get() = File(folder, "photo.jpg")

    private val parts = listOf(
        Part("photo.jpg", PHOTO, PHOTO_SIZE, PHOTO_SHA),
        Part(
            "vae_encoder_fp16.onnx", "$MODEL/vae_encoder_fp16.onnx", 2465800,
            "07ff412c05c3b1ba6b1e5346f51c1d46442c22d6c53a475f8fc3f4dd7bad815b",
        ),
        Part(
            "vae_decoder_fp16.onnx", "$MODEL/vae_decoder_fp16.onnx", 2467705,
            "83831c972e6a08f64bb9641d5433c9c848bae464673d5b954916918a13606eec",
        ),
        Part(
            "unet_fp16.onnx", "$MODEL/unet_fp16.onnx", 781851180,
            "13727d2e15a6c691319a3c3ec9b8eac95476bceed1efdf126157cdc1499fd619",
        ),
    )

    val ready get() = parts.all { File(folder, it.name).length() == it.size }

    /** Fetches what is missing, and goes on where an earlier try stopped. [progress] gets the MB so far and in all. */
    fun fetch(progress: (Long, Long) -> Unit) {
        folder.mkdirs()
        val all = parts.sumOf { it.size }
        var before = 0L
        for (part in parts) {
            val done = File(folder, part.name)
            if (done.length() != part.size) {
                val partial = File(folder, part.name + ".part")
                var left = 6
                while (partial.length() < part.size) {
                    try {
                        download(part, partial) { progress((before + it) / MB, all / MB) }
                        break
                    } catch (e: IOException) {
                        // A short gap in the connection should not stop a long download.
                        if (--left == 0) throw IOException("The connection was lost (${e.message}). What arrived is kept", e)
                        Thread.sleep(5_000)
                    }
                }
                if (partial.length() != part.size || sha256(partial) != part.sha256) {
                    partial.delete()
                    throw IOException("${part.name} arrived damaged. Try again.")
                }
                if (!partial.renameTo(done)) throw IOException("Could not keep ${part.name}.")
            }
            before += part.size
        }
    }

    private fun download(part: Part, to: File, progress: (Long) -> Unit) {
        val connection = URL(part.url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 60_000
        if (to.length() > 0) connection.setRequestProperty("Range", "bytes=${to.length()}-")
        try {
            val code = connection.responseCode
            if (code !in listOf(HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL)) {
                throw IOException("The download was refused ($code).")
            }
            val goesOn = code == HttpURLConnection.HTTP_PARTIAL
            var size = if (goesOn) to.length() else 0L
            var shown = 0L
            connection.inputStream.use { input ->
                java.io.FileOutputStream(to, goesOn).use { output ->
                    val buffer = ByteArray(1 shl 18)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        size += count
                        if (size - shown > 2 * MB) {
                            shown = size
                            progress(size)
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val MB = 1_000_000L
        const val MODEL = "https://huggingface.co/dror201031/DreamLite-mobile-ONNX-WebGPU/resolve/" +
            "0f70bf088c34483139b7d2ec59e0cb8447658e05"
        const val PHOTO = "https://raw.githubusercontent.com/calda/desktop-wallpapers/" +
            "57879d4f4ada2993b1a7f61d15bc242a6a04374b/Desktop%20Wallpapers/Kamole%20Park%20I.jpg"
        const val PHOTO_SIZE = 1811106L
        const val PHOTO_SHA = "66fa5b6a2278cafbe7bbe65f8b10884211033fdc5200c490edfefd654d4635b0"
    }
}
