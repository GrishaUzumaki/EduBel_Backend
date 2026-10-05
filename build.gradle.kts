plugins {
    kotlin("jvm") version "2.4.20"
    kotlin("plugin.serialization") version "1.9.23"
}

group = "org.example"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(kotlin("test"))
    implementation("io.ktor:ktor-server-core-jvm:2.3.7")
    implementation("io.ktor:ktor-server-netty-jvm:2.3.7")

    // Exposed (Для выполнения SQL запросов из Kotlin)
    implementation("org.jetbrains.exposed:exposed-core:0.45.0")
    implementation("org.jetbrains.exposed:exposed-jdbc:0.45.0")

    // Драйвер PostgreSQL для подключения к локальной базе
    implementation("org.postgresql:postgresql:42.7.1")
    //Добавил логгер для сервак
    implementation("ch.qos.logback:logback-classic:1.4.14")

    // Поддержка JSON для общения с Android
    implementation("io.ktor:ktor-server-content-negotiation-jvm:2.3.7")
    implementation("io.ktor:ktor-serialization-gson-jvm:2.3.7")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")

    implementation("org.jetbrains.exposed:exposed-java-time:0.45.0")
}

kotlin {
    jvmToolchain(26)
}

tasks.test {
    useJUnitPlatform()
}