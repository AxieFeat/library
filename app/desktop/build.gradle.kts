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

tasks.register<JavaExec>("verifyDesktop") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("ru.library.desktop.DesktopScenario")
}
tasks.register<JavaExec>("verifyServices") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("ru.library.desktop.ServiceScenario")
}
