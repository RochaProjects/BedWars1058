plugins {
    `java-library`
    id("io.papermc.paperweight.userdev") version "2.0.0-beta.24"
}

group = "com.andrei1058.bedwars"
version = "26.3-SNAPSHOT"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

dependencies {
    // Pin the dev bundle used for the first 26.3 compatibility slice.
    paperweight.paperDevBundle("26.3.build.277-stable")
    // The legacy reactor remains the source of truth for the API and game core.
    // Build it first with Maven; this adapter compiles against those exact jars.
    compileOnly(files(
        "../bedwars-api/target/bedwars-api-26.3-SNAPSHOT.jar",
        "../versionsupport_common/target/versionsupport-common-26.3-SNAPSHOT.jar",
        "../bedwars-plugin/target/BedWarsAndMinigames.jar"
    ))
    testCompileOnly(files("../bedwars-api/target/bedwars-api-26.3-SNAPSHOT.jar"))
}

// Minecraft 26.1+ is un-obfuscated; this artifact is built in Mojang mappings
// and is intended for Paper only.
paperweight.reobfArtifactConfiguration =
    io.papermc.paperweight.userdev.ReobfArtifactConfiguration.MOJANG_PRODUCTION

tasks.withType<JavaCompile>().configureEach {
    options.release.set(25)
    options.encoding = "UTF-8"
}

tasks.register<org.gradle.api.tasks.bundling.Jar>("adapterProbeJar") {
    dependsOn(tasks.named("testClasses"))
    archiveFileName.set("Paper263AdapterProbe.jar")
    destinationDirectory.set(layout.buildDirectory.dir("adapter-probe"))
    from(sourceSets.test.get().output)
}
