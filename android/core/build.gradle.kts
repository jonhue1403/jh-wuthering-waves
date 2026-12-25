import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins { kotlin("jvm") }
kotlin { jvmToolchain(17) }
dependencies {
    testImplementation("junit:junit:4.13.2")
    // Same runtime and API as the Android app, with desktop binaries.
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.26.0")
}

/**
 * The PP-OCRv6 models (Apache 2.0) the desktop version installs from PyPI. They are
 * fetched at build time so 31 MB of binaries stay out of git history.
 */
abstract class FetchOcrModels : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun fetch() {
        val wheel = temporaryDir.resolve("models.whl")
        URI(url.get()).toURL().openStream().use { input -> wheel.outputStream().use(input::copyTo) }
        val digest = MessageDigest.getInstance("SHA-256").digest(wheel.readBytes()).joinToString("") { "%02x".format(it) }
        check(digest == sha256.get()) { "The downloaded OCR models do not match the pinned checksum" }
        ZipFile(wheel).use { zip ->
            mapOf("det/det.onnx" to "ocr-det.onnx", "rec/rec.onnx" to "ocr-rec.onnx", "ppocrv6_dict.txt" to "ocr-dictionary.txt")
                .forEach { (source, name) ->
                    val entry = checkNotNull(zip.getEntry("onnxocr/models/ppocrv6/small/$source")) { "Missing $source" }
                    zip.getInputStream(entry).use { input ->
                        outputDirectory.file(name).get().asFile.outputStream().use(input::copyTo)
                    }
                }
        }
        wheel.delete()
    }
}

val fetchOcrModels = tasks.register<FetchOcrModels>("fetchOcrModels") {
    url = "https://files.pythonhosted.org/packages/67/eb/ea27075bee4c900dcf21b7301d8d02d1df59efcba9ebda764cb833ba3872/onnxocr_ppocrv6-0.0.3-py3-none-any.whl"
    sha256 = "db5fbfb12be9188d5e0c6a78d3c594b7ecc949ecbf549e9ef36dcf95e363b105"
    outputDirectory = layout.buildDirectory.dir("ocr-models")
}

tasks.test {
    dependsOn(fetchOcrModels)
    maxHeapSize = "1g"
    systemProperty("ocr.models", layout.buildDirectory.dir("ocr-models").get().asFile.path)
    systemProperty("repo.root", rootProject.projectDir.parentFile.path)
}
