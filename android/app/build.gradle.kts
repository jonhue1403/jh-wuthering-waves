plugins {
    id("com.android.application")
    kotlin("android")
}
android {
    namespace = "com.jh.wuwa"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.jh.wuwa.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.3.0-prototype"
        // Wuthering Waves itself needs a 64-bit ARM phone.
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.jvmArgs(
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.security=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
            )
        }
    }
    lint { abortOnError = true }
    androidResources { noCompress += "onnx" }
    // The echo model is shared with the desktop version.
    sourceSets["main"].assets.srcDir(rootProject.projectDir.parentFile.resolve("assets/echo_model"))
    buildTypes {
        release { isMinifyEnabled = false }
    }
}
evaluationDependsOn(":core")

dependencies {
    implementation(project(":core"))
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.26.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
}

androidComponents.onVariants { variant ->
    @Suppress("UNCHECKED_CAST")
    val models = project(":core").tasks.named("fetchOcrModels") as TaskProvider<Task>
    val copy = tasks.register<PackageOcrModels>("package${variant.name.replaceFirstChar { it.uppercase() }}OcrModels") {
        source.from(models)
    }
    variant.sources.assets?.addGeneratedSourceDirectory(copy, PackageOcrModels::output)
}

abstract class PackageOcrModels : DefaultTask() {
    @get:InputFiles abstract val source: ConfigurableFileCollection
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun copy() = source.asFileTree.forEach { it.copyTo(output.file(it.name).get().asFile, overwrite = true) }
}
