# Paper 26.3 platform bridge

This Gradle module is the Paper-only migration path for Minecraft 26.3. It uses
Paper's dev bundle and Java 25, and pins the initial development bundle to
`26.3.build.277-stable` so builds do not silently move to another server API.

The module contains the Paper 26.3 implementation of BedWars' `VersionSupport`
contract and the mapped server internals needed for TNT resistance. The build
script first packages the Maven core, compiles this module, then adds its Java
25 classes to the final shaded JAR. The Bukkit scoreboard provider lives in
the Maven core and is selected for unversioned Paper servers.

Use `../scripts/build-paper-26.3.sh` from the repository root to build the
installable plugin. `./gradlew clean compileJava` here checks the adapter only.
