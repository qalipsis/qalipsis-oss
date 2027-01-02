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
    id("com.google.devtools.ksp")
    id("io.aeris-consulting.catadioptre")
    kotlin("plugin.allopen")
    `java-test-fixtures`
}

description = "QALIPSIS API Kotlin DSL"

dependencies {
    api(platform(project(":qalipsis-dev-platform")))
    compileOnly("io.aeris-consulting:catadioptre-annotations")

    implementation(project(":qalipsis-api-dev"))
    implementation("cool.graph:cuid-java")
    implementation("jakarta.annotation:jakarta.annotation-api")
    implementation("io.micronaut:micronaut-inject-java")
    implementation("io.micronaut.validation:micronaut-validation")

    // Required to make the scenario projects build.
    api("io.micronaut:micronaut-runtime")

    ksp(platform(project(":qalipsis-dev-platform")))
    ksp("io.micronaut:micronaut-inject-kotlin")
    ksp("io.micronaut.validation:micronaut-validation-processor")
    ksp("io.micronaut:micronaut-graal")

    testImplementation(project(":qalipsis-test"))
    testImplementation(testFixtures(project(":qalipsis-api-common")))
    testImplementation("io.aeris-consulting:catadioptre-kotlin")

    testFixturesApi(platform(project(":qalipsis-dev-platform")))
    testFixturesImplementation(testFixtures(project(":qalipsis-api-common")))
}
