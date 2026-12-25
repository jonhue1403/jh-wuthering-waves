package com.jh.wuwa.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.FloatBuffer
import javax.imageio.ImageIO
import org.junit.Assume.assumeTrue

/** The real recognition models and real desktop game screenshots from the repository. */
internal object Models {
    private val repository = File(System.getProperty("repo.root"))
    private val environment = OrtEnvironment.getEnvironment()

    val textReader by lazy {
        val directory = File(System.getProperty("ocr.models"))
        TextReader(
            load(directory.resolve("ocr-det.onnx")), load(directory.resolve("ocr-rec.onnx")),
            directory.resolve("ocr-dictionary.txt").readLines(),
        )
    }
    val echoDetector by lazy { EchoDetector(load(repository.resolve("assets/echo_model/echo.onnx"))) }

    private fun load(file: File): TensorModel {
        val session = environment.createSession(file.path)
        return TensorModel { input, shape ->
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), shape).use { tensor ->
                session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                    val output = result[0] as OnnxTensor
                    val data = FloatArray(output.floatBuffer.remaining()).also { output.floatBuffer.get(it) }
                    Tensor(data, output.info.shape)
                }
            }
        }
    }

    /** Loads a screenshot at the width the phone app captures. Skips when only `android/` is checked out. */
    fun screenshot(name: String, width: Int = 1280, atMs: Long = 0): ColorFrame {
        val file = repository.resolve("tests/images/$name")
        assumeTrue("Needs the full repository for $name", file.isFile)
        val source = ImageIO.read(file)
        val height = Math.round(source.height * width / source.width.toFloat())
        val scaled = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        scaled.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(source, 0, 0, width, height, null)
            dispose()
        }
        return ColorFrame(width, height, scaled.getRGB(0, 0, width, height, null, 0, width), atMs)
    }
}
