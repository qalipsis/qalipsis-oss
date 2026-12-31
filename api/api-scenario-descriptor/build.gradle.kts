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
    kotlin("plugin.allopen")
}

description = "QALIPSIS API for the declarative scenarios"

dependencies {
    api(platform(project(":qalipsis-dev-platform")))
    api(project(":qalipsis-api-common"))
    api(project(":qalipsis-api-dsl"))

    ksp(platform(project(":qalipsis-dev-platform")))
    ksp(project(":qalipsis-api-processors"))
    ksp("io.micronaut:micronaut-inject-kotlin")
    ksp("io.micronaut:micronaut-graal")

    testImplementation(project(":qalipsis-test"))
    testImplementation(testFixtures(project(":qalipsis-api-common")))
}
