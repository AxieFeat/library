plugins {
    base
    id("com.diffplug.spotless") version "7.0.4" apply false
    id("org.springframework.boot") version "4.0.10" apply false
    id("org.openjfx.javafxplugin") version "0.1.0" apply false
}
subprojects {
    apply(plugin = "java")
    apply(plugin = "com.diffplug.spotless")
    extensions.configure<com.diffplug.gradle.spotless.SpotlessExtension> {
        java { googleJavaFormat("1.25.2").reflowLongStrings(false) }
    }
    repositories { mavenCentral() }
    group = "ru.library"
    version = "1.0.0"
    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion.set(JavaLanguageVersion.of(21))
    }
    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:unchecked", "-Xlint:deprecation"))
    }
    tasks.withType<Test>().configureEach { useJUnitPlatform() }
}
configure(listOf(project(":catalog"), project(":circulation"))) {
    apply(plugin = "org.springframework.boot")
    dependencies {
        "implementation"(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
        "implementation"(project(":common"))
        "implementation"("org.springframework.boot:spring-boot-starter-webmvc")
        "implementation"("org.springframework.boot:spring-boot-starter-jdbc")
        "implementation"("org.springframework.boot:spring-boot-starter-validation")
        "implementation"("org.springframework.boot:spring-boot-starter-flyway")
        "implementation"("org.flywaydb:flyway-database-postgresql")
        "implementation"("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.0.2")
        "runtimeOnly"("org.postgresql:postgresql")
    }
}
