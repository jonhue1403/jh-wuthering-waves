package com.jh.wuwa.runtime

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.jh.wuwa.core.ColorFrame
import com.jh.wuwa.core.EchoDetector
import com.jh.wuwa.core.HealthBars
import com.jh.wuwa.core.PositionReading
import com.jh.wuwa.core.RewardMarker
import com.jh.wuwa.core.SenseRequest
import com.jh.wuwa.core.Senses
import com.jh.wuwa.core.Tensor
import com.jh.wuwa.core.TensorModel
import com.jh.wuwa.core.TextReader
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Recognises one image. Implementations may be slow and are called from one worker thread. */
internal interface ScreenReader {
    fun read(frame: ColorFrame, request: SenseRequest): Senses
    fun close() = Unit
}

/**
 * Runs text recognition and echo detection off the capture and main threads. One image is
 * processed at a time and images offered meanwhile are dropped, so results stay current.
 * Models load on first use and are released when capture ends.
 */
internal object Perception {
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "JHWuwaPerception").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
    }
    private val busy = AtomicBoolean(false)
    private var reader: ScreenReader? = null // Confined to the worker thread.

    /** Replaced in tests, which cannot load Android model binaries. */
    @Volatile internal var createReader: (Context) -> ScreenReader = ::OnnxScreenReader

    val idle: Boolean get() = !busy.get()

    fun submit(
        context: Context,
        frame: ColorFrame,
        request: SenseRequest,
        onResult: (Senses) -> Unit,
        onFailure: (String) -> Unit,
    ) {
        if (!busy.compareAndSet(false, true)) return
        worker.execute {
            try {
                val active = reader ?: createReader(context.applicationContext).also { reader = it }
                val started = SystemClock.elapsedRealtime()
                val result = active.read(frame, request)
                Log.i("JHWuwaPerception", "text=${request.text} echoes=${result.echoes?.boxes?.map { "%.2f,%.2f %.2fx%.2f".format(it.center.x, it.center.y, it.right - it.left, it.bottom - it.top) }} lines=${result.text?.items?.size} " +
                    "map=${result.map} position=${result.position?.text} camera=${result.position?.camera?.toInt()} " +
                    "enemies=${result.enemies?.bars?.size} low=${result.enemies?.lowHealth} marker=${result.marker?.point} " +
                    "ms=${SystemClock.elapsedRealtime() - started}")
                onResult(result)
            } catch (error: Exception) {
                onFailure(error.message ?: error.javaClass.simpleName)
            } catch (error: LinkageError) {
                onFailure("this phone's processor is not supported (${error.javaClass.simpleName})")
            } catch (_: OutOfMemoryError) {
                onFailure("not enough free memory")
            } finally {
                busy.set(false)
            }
        }
    }

    fun release() = worker.execute {
        reader?.close()
        reader = null
    }
}

private class OnnxScreenReader(private val context: Context) : ScreenReader {
    private val environment = OrtEnvironment.getEnvironment()
    private val sessions = mutableListOf<OrtSession>()
    private val text by lazy(LazyThreadSafetyMode.NONE) {
        val dictionary = context.assets.open("ocr-dictionary.txt").bufferedReader().use { it.readLines() }
        TextReader(load("ocr-det.onnx"), load("ocr-rec.onnx"), dictionary)
    }
    private val echoes by lazy(LazyThreadSafetyMode.NONE) { EchoDetector(load("echo.onnx")) }

    override fun read(frame: ColorFrame, request: SenseRequest) = Senses(
        if (request.text) text.read(frame, request.area) else null,
        if (request.echoes) echoes.detect(frame) else null,
        request.map?.let { it.locator.read(frame, it.phase) },
        // Without a corner the frame itself is the corner: nothing else was asked for.
        if (request.position) (frame.corner ?: frame).let { PositionReading(text.readLine(it), it.capturedAtMs, it.camera) } else null,
        if (request.enemies) HealthBars.find(frame) else null,
        if (request.marker) RewardMarker.find(frame) else null,
    )

    private fun load(asset: String): TensorModel {
        val session = OrtSession.SessionOptions().use { options ->
            // Leave most cores to the game.
            options.setIntraOpNumThreads(2)
            environment.createSession(context.assets.open(asset).use { it.readBytes() }, options)
        }
        sessions += session
        val inputName = session.inputNames.first()
        return TensorModel { input, shape ->
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), shape).use { tensor ->
                session.run(mapOf(inputName to tensor)).use { result ->
                    val output = result[0] as OnnxTensor
                    val buffer = output.floatBuffer
                    Tensor(FloatArray(buffer.remaining()).also { buffer.get(it) }, output.info.shape)
                }
            }
        }
    }

    override fun close() = sessions.forEach { it.close() }
}
