import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val lwjgl = "3.3.6"
val ffmpeg = "7.1.1-1.5.12"
val javacpp = "1.5.12"
val os = "windows-x86_64"

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    for (m in listOf("lwjgl", "lwjgl-glfw", "lwjgl-opengl")) {
        implementation("org.lwjgl:$m:$lwjgl")
        runtimeOnly("org.lwjgl:$m:$lwjgl:natives-windows")
    }
    implementation("org.bytedeco:javacpp:$javacpp")
    runtimeOnly("org.bytedeco:javacpp:$javacpp:$os")
    implementation("org.bytedeco:ffmpeg:$ffmpeg")
    runtimeOnly("org.bytedeco:ffmpeg:$ffmpeg:$os-gpl")
    implementation("net.java.dev.jna:jna:5.17.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation(compose.desktop.uiTestJUnit4)
}

/** Файлы, общие с Android. Классы Android для них подменяет пакет compat. */
val common = listOf(
    "model/*", "engine/FramePlan.kt", "engine/gl/Shaders.kt", "engine/gl/Compositor.kt", "engine/gl/Gl.kt",
    "engine/export/MixSession.kt", "engine/export/ExportSettings.kt",
    "data/Beats.kt", "data/WebImage.kt", "data/PhotonFile.kt", "data/Sfx.kt", "data/ProjectStore.kt",
    "ui/Theme.kt", "ui/Icons.kt", "ui/Components.kt", "ui/Brand.kt",
    "ui/editor/EditorViewModel.kt", "ui/editor/Panels.kt", "ui/editor/MotionPanels.kt", "ui/editor/PreviewPane.kt",
    "ui/editor/TimelineDraw.kt", "ui/editor/TimelineDrag.kt", "ui/editor/Tools.kt",
)

val syncCommon by tasks.registering(Sync::class) {
    from(rootProject.file("app/src/main/java")) { include(common.map { "com/photon/edit/$it" }) }
    into(layout.buildDirectory.dir("common"))
}

val syncFonts by tasks.registering(Sync::class) {
    from(rootProject.file("app/src/main/res/font"))
    into(layout.buildDirectory.dir("fonts/font"))
}

kotlin.sourceSets.main { kotlin.srcDir(syncCommon) }
sourceSets.main { resources.srcDir(layout.buildDirectory.dir("fonts")) }
tasks.processResources { dependsOn(syncFonts) }

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.add("androidx.compose.foundation.layout.ExperimentalLayoutApi")
        optIn.add("androidx.compose.foundation.ExperimentalFoundationApi")
        optIn.add("androidx.compose.ui.ExperimentalComposeUiApi")
    }
}

tasks.test {
    systemProperty("photon.dir", layout.buildDirectory.dir("test-data").get().asFile.path)
    maxHeapSize = "2g"
    testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

tasks.register<JavaExec>("shots") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set((findProperty("main") ?: "com.photon.edit.ShotsKt").toString())
    jvmArgs("-Dfile.encoding=UTF-8")
    systemProperty("photon.dir", layout.buildDirectory.dir("shots-data").get().asFile.path)
    systemProperty("shots.out", (findProperty("out") ?: "build/shots").toString())
    systemProperty("shots.media", (findProperty("media") ?: "media").toString())
}

compose.desktop {
    application {
        mainClass = "com.photon.edit.MainKt"
        jvmArgs += listOf("-Xmx3g", "-Dfile.encoding=UTF-8")
        buildTypes.release.proguard { isEnabled.set(false) }
        nativeDistributions {
            targetFormats(TargetFormat.AppImage)
            packageName = "Photon"
            packageVersion = "1.3.0"
            vendor = "Photon"
            modules("java.desktop", "jdk.unsupported", "java.management", "java.net.http", "java.instrument")
            windows { iconFile.set(project.file("photon.ico")) }
        }
    }
}
