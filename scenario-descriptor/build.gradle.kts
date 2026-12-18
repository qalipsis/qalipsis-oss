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
    `java-test-fixtures`
    id("me.champeau.jmh") version "0.7.2"
}

description = "QALIPSIS declarative scenarios"

allOpen {
    annotations(
        "jakarta.inject.Singleton",
        "org.openjdk.jmh.annotations.State"
    )
}

kapt {
    correctErrorTypes = true
    useBuildCache = false
}

jmh {
    includeTests.set(true)
    jvmArgsAppend.set(listOf("-Duser.language=en"))
    fork.set(1)
    warmupIterations.set(5)
    warmup.set("1s")
    iterations.set(5)
    timeOnIteration.set("1s")
    threads.set((project.findProperty("jmhThreads") as String?)?.toInt() ?: 1)
    benchmarkMode.set(listOf("avgt"))
    timeUnit.set("ns")
    profilers.set(listOf("gc"))
    project.findProperty("jmhInclude")?.let { includes.set(listOf(it.toString())) }
    // Runs the benchmarks with a native JDK when the toolchain is emulated.
    System.getenv("QALIPSIS_TEST_JAVA_HOME")?.takeIf { it.isNotBlank() }?.let { jvm.set("$it/bin/java") }
}

// The assembler of the test fixtures uses the internal classes, as the tests do.
kotlin.target.compilations.getByName("testFixtures")
    .associateWith(kotlin.target.compilations.getByName("main"))

dependencies {
    api(platform(project(":qalipsis-dev-platform")))

    api(project(":qalipsis-api-scenario-descriptor"))

    implementation(project(":qalipsis-shared"))

    implementation("dev.cel:compiler")
    implementation("dev.cel:runtime")
    implementation("com.google.re2j:re2j")
    implementation("io.micronaut:micronaut-core")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml")
    implementation("io.micronaut:micronaut-validation")

    kapt(platform(project(":qalipsis-dev-platform")))
    kapt("io.micronaut:micronaut-inject-java")

    testFixturesImplementation(platform(project(":qalipsis-dev-platform")))
    testFixturesImplementation(project(":qalipsis-shared"))
    testFixturesImplementation("io.micronaut:micronaut-inject")

    testImplementation(platform(project(":qalipsis-dev-platform")))
    testImplementation(project(":qalipsis-test"))
    testImplementation("com.networknt:json-schema-validator")
    testImplementation(testFixtures(project(":qalipsis-runtime")))
    testRuntimeOnly(project(":qalipsis-runtime"))
    testRuntimeOnly(project(":qalipsis-head"))
    testRuntimeOnly(project(":qalipsis-factory"))

    kaptTest(platform(project(":qalipsis-dev-platform")))
    kaptTest("io.micronaut:micronaut-inject-java")
    kaptTest(project(":qalipsis-api-processors"))
}
