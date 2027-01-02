/*
 * QALIPSIS
 * Copyright (C) 2022 AERIS IT Solutions GmbH
 *
 * This program is dual-licensed: you may use, modify and distribute it under the terms of either
 *
 *   1. the GNU Affero General Public License as published by the Free Software Foundation,
 *      either version 3 of the License, or (at your option) any later version; or
 *   2. a commercial license agreement concluded with AERIS IT Solutions GmbH.
 *
 * Under the GNU Affero General Public License, this program is distributed in the hope that it
 * will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 * For the commercial license, see LICENSE-COMMERCIAL.md at the root of the repository.
 *
 */

import org.graalvm.buildtools.gradle.tasks.BuildNativeImageTask

plugins {
    kotlin("jvm")
    id("com.google.devtools.ksp")
    id("org.graalvm.buildtools.native")
}

description = "QALIPSIS native executables"

/**
 * Libraries of a head alone, without any scenario.
 */
val headClasspath = configurations.create("headClasspath") {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}

dependencies {
    implementation(platform(project(":qalipsis-dev-platform")))
    implementation(project(":qalipsis-runtime"))
    implementation(project(":qalipsis-head"))
    implementation(project(":qalipsis-factory"))

    headClasspath(platform(project(":qalipsis-dev-platform")))
    headClasspath(project(":qalipsis-runtime"))
    headClasspath(project(":qalipsis-head"))

    ksp(platform(project(":qalipsis-dev-platform")))
    ksp("io.micronaut:micronaut-inject-kotlin")
    ksp(project(":qalipsis-api-processors"))

    testImplementation(platform(project(":qalipsis-dev-platform")))
    testImplementation(project(":qalipsis-test"))
    testImplementation(testFixtures(project(":qalipsis-shared")))
    testImplementation(testFixtures(project(":qalipsis-runtime")))
    testImplementation("org.testcontainers:testcontainers-postgresql")
}

/**
 * Memory of the native compiler, which would take by default most of the one of the machine.
 */
val builderMemory = providers.gradleProperty("nativeBuilderMemory").orElse("12g")

/**
 * Compiles faster less optimized executables, to verify them.
 */
val isQuickBuild = providers.gradleProperty("nativeQuickBuild").map(String::toBoolean).orElse(false)

/**
 * Folder of the executables already compiled for the platform of the image, to not compile them again.
 */
val compiledExecutables = providers.gradleProperty("nativeExecutablesDir")

val dockerImage = "ghcr.io/qalipsis/qalipsis-native:${project.version.toString().lowercase()}"

graalvmNative {
    // GraalVM is the one of GRAALVM_HOME, not one provisioned by the toolchains.
    toolchainDetection.set(false)
    metadataRepository {
        enabled.set(true)
    }
    binaries.named("main") {
        imageName.set("qalipsis")
    }
    binaries.create("head") {
        imageName.set("qalipsis-head")
        classpath(headClasspath)
    }
    binaries.configureEach {
        mainClass.set("io.qalipsis.runtime.Qalipsis")
        quickBuild.set(isQuickBuild)
        jvmArgs.add("-Xmx${builderMemory.get()}")
        // Executable on any CPU of the architecture, not only on the one of the build machine.
        buildArgs.add("-march=compatibility")
        buildArgs.addAll("-H:+UnlockExperimentalVMOptions", "-H:+ReportExceptionStackTraces")
    }
}

val prepareNativeImage = tasks.register<Sync>("prepareNativeImage") {
    group = "docker"
    description = "Stages the Dockerfile and the native executables under build/docker."
    from("src/main/docker")
    if (compiledExecutables.isPresent) {
        from(compiledExecutables)
    } else {
        from(tasks.withType<BuildNativeImageTask>().matching { it.name in setOf("nativeCompile", "nativeHeadCompile") })
        include("Dockerfile", "qalipsis", "qalipsis-head", "*.so")
    }
    into(layout.buildDirectory.dir("docker"))
}

val buildNativeImage = tasks.register<Exec>("buildNativeImage") {
    group = "docker"
    description = "Builds the Docker image of the native executables, which have to be compiled for Linux."
    dependsOn(prepareNativeImage)
    commandLine("docker", "build", "--tag", dockerImage, prepareNativeImage.get().destinationDir.absolutePath)
}

tasks.named<Test>("integrationTest") {
    // The native compilation is too long for the usual builds: see the task nativeIntegrationTest.
    exclude("**/*")
}

tasks.register<Test>("nativeIntegrationTest") {
    group = "verification"
    description = "Runs the native executables in containers."
    dependsOn(buildNativeImage)
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    systemProperty("qalipsis.native-image", dockerImage)
    systemProperty("qalipsis.expected-version", project.version.toString())
}

// The module only provides executables.
tasks.withType<AbstractPublishToMaven>().configureEach {
    enabled = false
}
