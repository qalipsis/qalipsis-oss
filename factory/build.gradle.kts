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

plugins {
    kotlin("jvm")
    kotlin("kapt")
    kotlin("plugin.allopen")
    kotlin("plugin.serialization")
    `java-test-fixtures`
    id("me.champeau.jmh") version "0.7.2"
}

description = "QALIPSIS Factory microservice"

allOpen {
    annotations(
        "io.micronaut.aop.Around",
        "jakarta.inject.Singleton",
        "io.micronaut.context.annotation.Factory",
        "io.qalipsis.api.annotations.StepConverter",
        "io.qalipsis.api.annotations.StepDecorator",
        "io.qalipsis.api.annotations.PluginComponent",
        "io.micronaut.context.annotation.Bean",
        "io.micronaut.validation.Validated",
        "org.openjdk.jmh.annotations.State"
    )
}

kotlin.sourceSets["test"].kotlin.srcDir("build/generated/source/kaptKotlin/catadioptre")

kapt {
    correctErrorTypes = true
    useBuildCache = false
}

jmh {
    includeTests.set(false)
    jvmArgsAppend.set(listOf("-Duser.language=en"))

    operationsPerInvocation.set(4)
    timeOnIteration.set("1s")
    threads.set(2)

    benchmarkMode.set(listOf("thrpt", "avgt"))
    timeUnit.set("us")
}

dependencies {
    api(platform(project(":qalipsis-dev-platform")))

    compileOnly("org.graalvm.nativeimage:svm")
    compileOnly("io.aeris-consulting:catadioptre-annotations")

    implementation(project(":qalipsis-shared"))
    implementation(project(":qalipsis-api-common"))
    implementation(project(":qalipsis-api-dsl"))
    implementation(project(":qalipsis-api-processors"))

    implementation("com.google.guava:guava")
    implementation("com.github.ben-manes.caffeine:caffeine")
    implementation("cool.graph:cuid-java:0.1.1")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    implementation("io.micronaut.micrometer:micronaut-micrometer-core")
    implementation("jakarta.annotation:jakarta.annotation-api")
    implementation("io.micronaut:micronaut-validation")
    implementation("io.micronaut:micronaut-runtime")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-protobuf")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-jdk8")
    implementation("com.tdunning:t-digest:3.3")
    implementation("org.hdrhistogram:HdrHistogram:2.1.12")
    implementation("com.h2database:h2")

    // Loads the declarative scenarios.
    runtimeOnly(project(":qalipsis-scenario-descriptor"))
    runtimeOnly("io.micronaut.sql:micronaut-jdbc-hikari")

    kapt(platform(project(":qalipsis-dev-platform")))
    kapt("io.micronaut:micronaut-inject-java")
    kapt("io.micronaut:micronaut-validation")
    kapt("io.micronaut:micronaut-graal")
    kapt(project(":qalipsis-api-processors"))
    kapt("io.aeris-consulting:catadioptre-annotations")
    kapt("org.jetbrains.kotlinx:kotlinx-serialization-protobuf")

    testImplementation(platform(project(":qalipsis-dev-platform")))
    testImplementation(project(":qalipsis-shared"))
    testImplementation(project(":qalipsis-test"))
    testImplementation("io.micronaut.test:micronaut-test-junit5")
    testImplementation("io.micronaut:micronaut-runtime")
    testImplementation("jakarta.annotation:jakarta.annotation-api")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core")
    testImplementation(testFixtures(project(":qalipsis-api-dsl")))
    testImplementation(testFixtures(project(":qalipsis-api-common")))
    testImplementation(testFixtures(project(":qalipsis-runtime")))
    testImplementation(testFixtures(project(":qalipsis-shared")))
    testImplementation(project(":qalipsis-head"))

    kaptTest(platform(project(":qalipsis-dev-platform")))
    kaptTest("io.micronaut:micronaut-inject-java")
    kaptTest(project(":qalipsis-api-processors"))

    jmh(project(":qalipsis-test"))
    //jmh("org.openjdk.jmh:jmh-generator-annprocess:1.36")
    //jmhAnnotationProcessor("org.openjdk.jmh:jmh-generator-annprocess:1.36")

    testFixturesImplementation(platform(project(":qalipsis-dev-platform")))
    testFixturesImplementation(project(":qalipsis-api-common"))
    testFixturesImplementation(project(":qalipsis-api-dsl"))
    testFixturesCompileOnly(project(":qalipsis-test"))
}

