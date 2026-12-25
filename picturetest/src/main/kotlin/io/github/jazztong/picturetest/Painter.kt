package io.github.jazztong.picturetest

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtEpDevice
import ai.onnxruntime.OrtHardwareDevice.OrtHardwareDeviceType
import ai.onnxruntime.OrtSession
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.system.Os
import android.util.Half
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.util.Random

/** What the model can run on, the fastest first. */
enum class Chip(val label: String, val library: String?) {
    AI("AI chip", "libQnnHtp.so"),
    GRAPHICS("graphics chip", "libQnnGpu.so"),
    PROCESSOR("processor", null),
}

/**
 * How to load the model.
 * @param size of the picture, which must be one that the pieces in the assets were made for
 * @param thorough lets the AI chip's part take longer to prepare, which should make it draw faster
 */
data class Setup(val chip: Chip, val size: Int, val thorough: Boolean = false)

class Drawing(val picture: Bitmap, val seconds: List<Pair<String, Double>>, val pieceSeconds: List<Double>) {
    val total = seconds.sumOf { it.second }
}

/** The model, loaded onto one chip. Loading takes long, so keep it for the next picture. */
@SuppressLint("HalfFloat") // The buffers hold half floats as shorts, which is how the runtime wants them.
class Painter(private val context: Context, files: ModelFiles, private val setup: Setup, say: (String) -> Unit) :
    AutoCloseable {
    private val chip = setup.chip
    private val size = setup.size
    private val small = size / 8
    private val environment = OrtEnvironment.getEnvironment()
    private val compiled = compiled(context).apply { mkdirs() }
    private val sessions = mutableListOf<OrtSession>()

    /** Parts that the chip could not take whole, with the reason. The processor helps with those. */
    val shared = mutableListOf<String>()
    val prepareSeconds: Double

    private val encoder: OrtSession
    private val unet: List<OrtSession>
    private val decoder: OrtSession

    init {
        val start = System.nanoTime()
        try {
            val all = pieces(files.unet.parentFile!!)
            if (chip == Chip.AI) {
                // One piece at a time, because preparing takes several times the memory of the piece itself.
                val parts = all.filterNot(::onProcessor)
                parts.forEachIndexed { index, file ->
                    val before = partSeconds()
                    say(
                        "Preparing the ${chip.label}, part ${index + 1} of ${parts.size}. This happens once." +
                            if (before.isEmpty()) "" else "\nSeconds for the parts so far: ${before.joinToString()}",
                    )
                    prepare(file)
                }
            }
            val opened = all.mapIndexed { index, file ->
                say("Loading onto the ${chip.label}, part ${index + 1} of ${all.size}")
                open(file)
            }
            encoder = opened.first()
            unet = opened.subList(1, opened.size - 1)
            decoder = opened.last()
        } catch (e: Throwable) {
            close()
            throw e
        }
        prepareSeconds = (System.nanoTime() - start) / 1e9
    }

    /**
     * The encoder, the drawing model in pieces and the decoder. They hold no weights but point into the downloaded
     * files, so they must lie beside those.
     */
    private fun pieces(folder: File): List<File> {
        val names = context.assets.list("pieces/$size")!!.sorted()
        return (names.filter { "encoder" in it } + names.filter { "unet" in it } + names.filter { "decoder" in it }).map {
            File(folder, "${size}_$it").also { file ->
                context.assets.open("pieces/$size/$it").use { from -> file.outputStream().use(from::copyTo) }
            }
        }
    }

    /** Half precision, which is all that the AI chip has, spoils the piece that gets the wish and the time ready. */
    private fun onProcessor(file: File) = chip == Chip.PROCESSOR || "processor" in file.name

    /** How long the parts took to prepare, also in earlier starts of the app. */
    fun partSeconds(): List<String> =
        compiled.listFiles { it -> it.name.startsWith(prefix) && it.name.endsWith(FINISHED) }!!.sortedBy { it.lastModified() }.map { it.readText() }

    private val prefix get() = "${chip.name}_${if (setup.thorough) "thorough" else "quick"}_${size}_"
    private fun kept(file: File) = File(compiled, prefix + file.name)
    private fun finished(file: File) = File(compiled, "${kept(file).name}$FINISHED")

    /** Has the AI chip's version of [file] made and stored, so that it only has to be loaded from then on. */
    private fun prepare(file: File) {
        if (finished(file).exists()) return
        val kept = kept(file)
        clear(kept)
        val start = System.nanoTime()
        try {
            session(file, whole = true, kept).close()
        } catch (e: Exception) {
            Log.w(TAG, "${chip.label} can't take ${file.name} whole", e)
            shared += "${file.name}: ${e.message?.take(300)}"
            clear(kept)
            session(file, whole = false, kept).close()
        }
        // Without this file the chip took nothing of the piece, and it is opened as it came.
        if (kept.exists()) finished(file).writeText("${(System.nanoTime() - start) / 1_000_000_000}")
    }

    private fun open(file: File): OrtSession {
        if (onProcessor(file)) return keep(session(file, whole = false))
        if (finished(file).exists()) {
            try {
                return keep(session(kept(file), whole = false))
            } catch (e: Exception) {
                // Prepared again on the next try.
                clear(kept(file))
                throw e
            }
        }
        return keep(
            try {
                session(file, whole = true)
            } catch (e: Exception) {
                Log.w(TAG, "${chip.label} can't take ${file.name} whole", e)
                shared += "${file.name}: ${e.message?.take(300)}"
                session(file, whole = false)
            },
        )
    }

    private fun keep(session: OrtSession) = session.also { sessions += it }

    private fun clear(kept: File) {
        compiled.listFiles { it -> it.name.startsWith(kept.name.removeSuffix(".onnx")) }?.forEach { it.delete() }
    }

    private fun session(file: File, whole: Boolean, prepared: File? = null): OrtSession =
        OrtSession.SessionOptions().use { options ->
            options.setSymbolicDimensionValue("seq_len", WORDS.toLong())
            // Otherwise every piece keeps the memory that it once needed.
            options.setCPUArenaAllocator(false)
            options.setMemoryPatternOptimization(false)
            if (chip.library != null && !onProcessor(file)) {
                val folder = context.applicationInfo.nativeLibraryDir
                val settings = mutableMapOf("backend_path" to "$folder/${chip.library}")
                if (chip == Chip.AI) {
                    settings["htp_performance_mode"] = "burst"
                    settings["enable_htp_fp16_precision"] = "1"
                    // Mode 2 takes several times as long to prepare as mode 1, and "enable_htp_graph_splitting", which would
                    // be quicker still, crashes on the third piece.
                    settings["htp_graph_finalization_optimization_mode"] = if (setup.thorough) "2" else "1"
                }
                options.addExecutionProvider(listOf(qualcomm(folder, chip)), settings)
            }
            // The processor has no half precision version of what this makes, and then refuses the model.
            options.addConfigEntry("optimization.disable_specified_optimizers", GELU)
            if (whole) options.addConfigEntry("session.disable_cpu_ep_fallback", "1")
            if (prepared != null) {
                options.addConfigEntry("ep.context_enable", "1")
                options.addConfigEntry("ep.context_file_path", prepared.path)
                options.addConfigEntry("ep.context_embed_mode", "0")
            }
            environment.createSession(file.path, options)
        }

    /** Loads Qualcomm's add-on once. The setting "backend_path" picks the chip, so its other devices will do too. */
    private fun qualcomm(folder: String, chip: Chip): OrtEpDevice {
        val wanted = if (chip == Chip.AI) OrtHardwareDeviceType.NPU else OrtHardwareDeviceType.GPU
        // A device that only pretends to be there can prepare a model but not run it.
        fun found() = environment.epDevices.filter { it.epName == QUALCOMM && it.device.metadata["is_virtual"] != "1" }
            .sortedBy { it.device.type != wanted }.firstOrNull()
        found()?.let { return it }
        // Where the AI chip finds its own part of the program.
        Os.setenv("ADSP_LIBRARY_PATH", folder, true)
        // Some phones hide their chips from apps. With this the add-on always offers at least one device.
        Os.setenv("ORT_QNN_ENABLE_CPU_BACKEND", "1", true)
        environment.registerExecutionProviderLibrary(QUALCOMM, "$folder/libonnxruntime_providers_qnn.so")
        return checkNotNull(found()) { "Qualcomm's add-on finds no chip on this phone" }
    }

    /** Draws [wish], one of the prepared ones, into the square [photo], in as many [steps]. */
    fun draw(photo: Bitmap, wish: String, steps: Int, seed: Long, say: (String) -> Unit): Drawing {
        val seconds = mutableListOf<Pair<String, Double>>()
        fun <T> timed(name: String, work: () -> T): T {
            val start = System.nanoTime()
            return work().also { seconds += name to (System.nanoTime() - start) / 1e9 }
        }

        say("Looking at the photo")
        val scene = timed("look at the photo") {
            val fitting = Bitmap.createScaledBitmap(photo, size, size, true)
            run(encoder, mapOf("image" to tensor(pixels(fitting), 1, 3, size, size)))
        }
        val random = Random(seed)
        val drawn = FloatArray(4 * small * small) { random.nextGaussian().toFloat() }
        val words = context.assets.open("wishes/$wish.f16").use { it.readBytes() }
        val count = words.size / 2 / WORD_SIZE
        // How much noise is left before every step, from the original's schedule for 1024.
        val sigmas = FloatArray(steps + 1) { (1 - it / steps.toFloat()).let { even -> STRETCH * even / (1 + (STRETCH - 1) * even) } }
        val pieceSeconds = DoubleArray(unet.size)
        for (step in 0 until steps) {
            say("Drawing, step ${step + 1} of $steps")
            timed("step ${step + 1}") {
                val change = runPieces(
                    mapOf(
                        "sample" to tensor(sideBySide(drawn, scene), 1, 4, small, 2 * small),
                        "timestep" to tensor(floatArrayOf(sigmas[step] * 1000), 1),
                        "encoder_hidden_states" to tensor(1, WORDS, WORD_SIZE) { buffer ->
                            buffer.put(ByteBuffer.wrap(words).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer())
                        },
                        "encoder_attention_mask" to tensor(FloatArray(WORDS) { if (it < count) 1f else 0f }, 1, WORDS),
                        "time_ids" to tensor(floatArrayOf(TOLD, TOLD), 1, 2),
                    ),
                    pieceSeconds,
                )
                val by = sigmas[step + 1] - sigmas[step]
                for (row in 0 until 4 * small) for (x in 0 until small) {
                    drawn[row * small + x] += by * change[row * 2 * small + x]
                }
            }
        }
        say("Finishing the picture")
        val picture = timed("finish") { picture(run(decoder, mapOf("latent" to tensor(drawn, 1, 4, small, small)))) }
        return Drawing(picture, seconds, pieceSeconds.map { it / steps })
    }

    private fun run(session: OrtSession, inputs: Map<String, OnnxTensor>): FloatArray = try {
        session.run(inputs).use { floats(it[0] as OnnxTensor) }
    } finally {
        inputs.values.forEach(OnnxTensor::close)
    }

    /** Hands what one piece of the drawing model gives to the pieces after it, and adds to the [seconds] of each. */
    private fun runPieces(inputs: Map<String, OnnxTensor>, seconds: DoubleArray): FloatArray {
        val known = inputs.toMutableMap()
        val results = mutableListOf<OrtSession.Result>()
        try {
            unet.forEachIndexed { index, piece ->
                val start = System.nanoTime()
                val result = piece.run(known.filterKeys { it in piece.inputNames })
                results += result
                result.forEach { (name, value) -> known[name] = value as OnnxTensor }
                seconds[index] += (System.nanoTime() - start) / 1e9
            }
            return floats(results.last()[0] as OnnxTensor)
        } finally {
            results.forEach(OrtSession.Result::close)
            inputs.values.forEach(OnnxTensor::close)
        }
    }

    private fun floats(tensor: OnnxTensor): FloatArray {
        val buffer = tensor.floatBuffer
        return FloatArray(buffer.remaining()).also(buffer::get)
    }

    private fun tensor(values: FloatArray, vararg shape: Int) = tensor(*shape) { buffer ->
        for (value in values) buffer.put(Half.toHalf(value))
    }

    private fun tensor(vararg shape: Int, fill: (ShortBuffer) -> Unit): OnnxTensor {
        val buffer = ByteBuffer.allocateDirect(2 * shape.reduce(Int::times)).order(ByteOrder.nativeOrder())
        fill(buffer.asShortBuffer())
        return OnnxTensor.createTensor(
            environment, buffer.asShortBuffer(), LongArray(shape.size) { shape[it].toLong() }, OnnxJavaType.FLOAT16,
        )
    }

    /** The model sees the picture that it draws on the left, and the photo on the right. */
    private fun sideBySide(left: FloatArray, right: FloatArray) = FloatArray(2 * left.size).also {
        for (row in 0 until 4 * small) {
            left.copyInto(it, row * 2 * small, row * small, (row + 1) * small)
            right.copyInto(it, row * 2 * small + small, row * small, (row + 1) * small)
        }
    }

    private fun pixels(photo: Bitmap): FloatArray {
        val colors = IntArray(size * size).also { photo.getPixels(it, 0, size, 0, 0, size, size) }
        return FloatArray(3 * size * size) {
            val shift = 16 - 8 * (it / (size * size))
            (colors[it % (size * size)] shr shift and 0xff) / 127.5f - 1
        }
    }

    private fun picture(values: FloatArray): Bitmap {
        val plane = size * size
        fun level(at: Int) = ((values[at] / 2 + 0.5f).coerceIn(0f, 1f) * 255).toInt()
        val colors = IntArray(plane) {
            (0xff shl 24) or (level(it) shl 16) or (level(plane + it) shl 8) or level(2 * plane + it)
        }
        return Bitmap.createBitmap(colors, size, size, Bitmap.Config.ARGB_8888)
    }

    override fun close() {
        sessions.forEach(OrtSession::close)
        sessions.clear()
    }

    companion object {
        private const val TAG = "Painter"
        private const val QUALCOMM = "QNNExecutionProvider"
        private const val FINISHED = ".finished"
        private const val GELU = "GeluFusionL1;GeluFusionL2;GeluFusion;BiasGeluFusion;FastGeluFusion;QuickGeluFusion"

        private fun compiled(context: Context) = File(context.filesDir, "compiled")

        /** How many parts are prepared. An app that was closed while preparing goes on from there. */
        fun preparedParts(context: Context) = compiled(context).listFiles { it -> it.name.endsWith(FINISHED) }?.size ?: 0

        /** Another version of the app may cut the model differently. */
        fun forget(context: Context) = compiled(context).deleteRecursively()

        /** The AI chip wants one fixed length, so shorter wishes are filled up and the rest is masked. */
        private const val WORDS = 64
        private const val WORD_SIZE = 2048

        /** The size that the model is told. It draws smaller pictures much better when it hears its usual size. */
        private const val TOLD = 1024f

        /** e to the power 1.15 */
        private const val STRETCH = 3.158193f
    }
}
