plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
}

group = "dev.myevent"
version = "0.1.0-SNAPSHOT"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

val paperApiVersion = "26.4.1.build.81-alpha"
// MockBukkit 4.134.1 is built against this exact Paper API version.
val mockBukkitPaperApiVersion = "26.3.build.272-stable"

dependencies {
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")

    implementation("org.xerial:sqlite-jdbc:3.55.0.0")

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // The pinned MockBukkit line is for Paper 26.3. It validates the exact API version,
    // so test classpaths use its matching Paper API while main code compiles against 26.4.1.
    testImplementation("io.papermc.paper:paper-api:$mockBukkitPaperApiVersion")
    testImplementation("org.mockbukkit.mockbukkit:mockbukkit-v26.3:4.134.1")
}

configurations.matching {
    it.name == "testCompileClasspath" || it.name == "testRuntimeClasspath"
}.configureEach {
    resolutionStrategy.force("io.papermc.paper:paper-api:$mockBukkitPaperApiVersion")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

tasks.processResources {
    val pluginVersion = project.version.toString()
    inputs.property("pluginVersion", pluginVersion)
    filesMatching("plugin.yml") {
        expand("version" to pluginVersion)
    }
}

// The plugin is deployed as one JAR. Paper API stays compileOnly and is never bundled.
tasks.jar {
    enabled = false
}

tasks.shadowJar {
    archiveClassifier.set("")
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
}
