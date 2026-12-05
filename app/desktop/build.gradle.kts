plugins {
    application
    id("org.openjfx.javafxplugin")
}
javafx {
    version = "21.0.10"
    modules("javafx.controls")
}
dependencies {
    implementation("com.fasterxml.jackson.core:jackson-databind:2.20.1")
    testImplementation("org.junit.jupiter:junit-jupiter:5.13.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
application { mainClass.set("ru.library.desktop.Launcher") }

// JavaFX and Jackson (including native libraries for the build platform) in one runnable JAR.
val fatJar by tasks.registering(Jar::class) {
    group = "build"
    description = "Builds the standalone desktop client JAR."
    archiveFileName.set("library-client.jar")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes("Main-Class" to application.mainClass.get(), "Multi-Release" to "true")
    }
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({ configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) } })
    exclude("module-info.class", "META-INF/versions/**/module-info.class",
        "META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA")
}
tasks.assemble { dependsOn(fatJar) }

tasks.named<CreateStartScripts>("startScripts") {
    doLast {
        val script = windowsScript
        val generated = script.readText()
        val newline = if ("\r\n" in generated) "\r\n" else "\n"
        val classpath = Regex("""(?m)^set CLASSPATH=[^\r\n]+""")
        val launch = Regex("""(?m)^"%JAVA_EXE%"[^\r\n]* -classpath [^\r\n]+""")
        check(classpath.findAll(generated).count() == 1 && launch.findAll(generated).count() == 1) {
            "The Windows launcher format changed. Check its relative classpath setup."
        }
        // cmd.exe can lose characters in an absolute classpath after a Unicode ZIP is unpacked.
        val portable = classpath.replace(generated) { it.value.replace("%APP_HOME%\\lib\\", "lib\\") }
        script.writeText(launch.replace(portable) {
            listOf(
                "pushd \"%APP_HOME%\"",
                "if errorlevel 1 goto fail",
                it.value,
                "set \"DESKTOP_JAVA_EXIT=%ERRORLEVEL%\"",
                "popd",
                """if not ""=="%DESKTOP_EXIT_CONSOLE%" exit %DESKTOP_JAVA_EXIT%""",
                "exit /b %DESKTOP_JAVA_EXIT%",
            ).joinToString(newline)
        })
    }
}

tasks.register<JavaExec>("verifyDesktop") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("ru.library.desktop.DesktopScenario")
}
tasks.register<JavaExec>("verifyDesktopOffline") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("ru.library.desktop.DesktopScenario")
    args("--offline")
}
tasks.register<JavaExec>("verifyServices") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("ru.library.desktop.ServiceScenario")
}
