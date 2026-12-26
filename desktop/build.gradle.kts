import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Desktop preview harness (not part of the APK): renders the real engine in a real OpenGL ES 3 context
// (EGL, off-screen, no display needed), e.g.  ./gradlew :desktop:shots
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

val lwjgl = "3.3.4"
dependencies {
    implementation(project(":engine"))
    implementation("org.lwjgl:lwjgl:$lwjgl")
    implementation("org.lwjgl:lwjgl-egl:$lwjgl")
    implementation("org.lwjgl:lwjgl-opengles:$lwjgl")
    runtimeOnly("org.lwjgl:lwjgl:$lwjgl:natives-linux")
    runtimeOnly("org.lwjgl:lwjgl-opengles:$lwjgl:natives-linux")
}

/** Class path for running the harness directly: java -cp $(./gradlew -q :desktop:printCp) com.endlessdrive.desktop.ShotsKt */
tasks.register("printCp") {
    val cp = sourceSets["main"].runtimeClasspath
    doLast { println(cp.asPath) }
}

tasks.register<JavaExec>("shots") {
    group = "verification"
    description = "Renders gameplay frames to desktop/build/shots."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.endlessdrive.desktop.ShotsKt")
    environment("EGL_PLATFORM", "surfaceless")
    args("shots", layout.buildDirectory.dir("shots").get().asFile.absolutePath)
}
