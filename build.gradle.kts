plugins {
    kotlin("jvm") version "1.9.10"
    id("com.github.johnrengelman.shadow") version "8.1.1"
    java
}

group = "mx.angelDL_.zTotems"
version = "1.0.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // Kotlin stdlib (will be shaded)
    implementation(kotlin("stdlib"))

    // HikariCP + SQLite JDBC (shaded)
    implementation("com.zaxxer:HikariCP:5.0.1")
    implementation("org.xerial:sqlite-jdbc:3.41.2.1")

    // Paper API should be provided by the server
    compileOnly("io.papermc.paper:paper-api:1.21.0-R0.1-SNAPSHOT")

    // If PacketEvents is packaged elsewhere on the server, mark compileOnly; otherwise add implementation and relocate if you want to shade it.
    // compileOnly("com.github.retrooper-packetevents:packetevents:2.10.0")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    kotlinOptions.jvmTarget = "17"
}

tasks {
    named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
        archiveClassifier.set("")
        // Relocate commonly conflicting libraries
        relocate("kotlin", "mx.angelDL_.ztotems.libs.kotlin")
        relocate("kotlinx", "mx.angelDL_.ztotems.libs.kotlinx")
        relocate("com.zaxxer.hikari", "mx.angelDL_.ztotems.libs.hikari")
        relocate("org.sqlite", "mx.angelDL_.ztotems.libs.sqlite")
        // Optionally relocate PacketEvents if packaged
        // relocate("com.github.retrooper.packetevents", "mx.angelDL_.ztotems.libs.packetevents")
    }
    build {
        dependsOn(named("shadowJar"))
    }
}
