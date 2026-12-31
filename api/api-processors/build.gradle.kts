/*
 * QALIPSIS
 * Copyright (C) 2025 AERIS IT Solutions GmbH
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

plugins {
    kotlin("jvm")
    kotlin("kapt")
    kotlin("plugin.serialization")
    id("com.google.devtools.ksp")
}

description = "QALIPSIS compile time processors"

kapt {
    includeCompileClasspath = true
}

/**
 * The tests of the processors of KAPT, kept for one release beside the ones of KSP: they compile the sources of the
 * tests again, with KAPT instead of KSP.
 */
val kaptProcessorsTest: SourceSet by sourceSets.creating {
    kotlin.srcDir("src/test/kotlin")
    resources.srcDir("src/test/resources")
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
// The tests access the internal declarations of the main sources.
kotlin.target.compilations.named(kaptProcessorsTest.name) {
    associateWith(kotlin.target.compilations.getByName("main"))
}
configurations[kaptProcessorsTest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[kaptProcessorsTest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

dependencies {
    api(platform(project(":qalipsis-dev-platform")))
    implementation(kotlin("reflect"))
    implementation(project(":qalipsis-api-dsl"))

    compileOnly("com.google.devtools.ksp:symbol-processing-api")
    implementation("com.squareup:javapoet:1.13.0")
    implementation("com.squareup:kotlinpoet:2.3.0")
    implementation("com.squareup:kotlinpoet-ksp:2.3.0")
    implementation("org.yaml:snakeyaml")

    api("io.micronaut:micronaut-inject-java")
    api("org.jetbrains.kotlinx:kotlinx-serialization-core-jvm")
    compileOnly("org.jetbrains.kotlinx:kotlinx-serialization-json")
    compileOnly("org.jetbrains.kotlinx:kotlinx-serialization-protobuf")
    api("io.micronaut.validation:micronaut-validation")
    api("io.micronaut:micronaut-inject")
    api("io.micronaut:micronaut-graal")

    // The processors of KSP of the module run on its own tests.
    kspTest(platform(project(":qalipsis-dev-platform")))
    kspTest("io.micronaut:micronaut-inject-kotlin")
    kspTest(files(sourceSets.main.map { it.runtimeClasspath }))

    "kapt${kaptProcessorsTest.name.replaceFirstChar(Char::uppercase)}"(platform(project(":qalipsis-dev-platform")))
    "kapt${kaptProcessorsTest.name.replaceFirstChar(Char::uppercase)}"("io.micronaut:micronaut-inject-java")
    "kapt${kaptProcessorsTest.name.replaceFirstChar(Char::uppercase)}"("io.micronaut:micronaut-inject")
    "kapt${kaptProcessorsTest.name.replaceFirstChar(Char::uppercase)}"("org.jetbrains.kotlinx:kotlinx-serialization-json")

    testImplementation(platform(project(":qalipsis-dev-platform")))
    testImplementation(project(":qalipsis-test"))
    testImplementation(project(":qalipsis-api-dsl"))
    testImplementation(project(":qalipsis-api-common"))
    testImplementation("io.micronaut.test:micronaut-test-junit5")
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json")
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-protobuf")
    testImplementation("jakarta.annotation:jakarta.annotation-api")
    testImplementation("io.micronaut:micronaut-runtime")
    testImplementation("io.micronaut:micronaut-inject")
    testImplementation(testFixtures(project(":qalipsis-api-common")))
}

tasks {
    // The tests of the processors of KSP are not processed with KAPT.
    matching { it.name == "kaptTestKotlin" || it.name == "kaptGenerateStubsTestKotlin" }.configureEach { enabled = false }

    val kaptProcessorsTestTask = register<Test>("kaptProcessorsTest") {
        description = "Runs the tests of the processors of KAPT."
        group = "verification"
        testClassesDirs = kaptProcessorsTest.output.classesDirs
        classpath = kaptProcessorsTest.runtimeClasspath
    }
    named("check") {
        dependsOn(kaptProcessorsTestTask)
    }
}
