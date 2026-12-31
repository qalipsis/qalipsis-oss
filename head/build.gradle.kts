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
    id("com.google.devtools.ksp")
    id("io.aeris-consulting.catadioptre")
    kotlin("plugin.allopen")
    kotlin("plugin.serialization")
    kotlin("plugin.noarg")
}

description = "QALIPSIS Head microservice"

dependencies {
    api(platform(project(":qalipsis-dev-platform")))

    compileOnly("io.aeris-consulting:catadioptre-annotations")
    compileOnly("io.swagger.core.v3:swagger-annotations")
    compileOnly("io.micronaut.data:micronaut-data-jdbc")

    implementation(project(":qalipsis-shared"))
    implementation(project(":qalipsis-cluster"))
    implementation(project(":qalipsis-api-common"))
    implementation(project(":qalipsis-api-dsl"))
    implementation(project(":qalipsis-api-processors"))
    implementation("com.varabyte.kotter:kotter-jvm:1.2.1")

    implementation("io.micronaut.security:micronaut-security")
    implementation("com.google.guava:guava")
    implementation("com.github.ben-manes.caffeine:caffeine")
    implementation("cool.graph:cuid-java")
    implementation("io.micronaut.micrometer:micronaut-micrometer-core")
    implementation("io.micronaut.data:micronaut-data-r2dbc")
    implementation("io.micronaut.data:micronaut-data-connection-jdbc")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-reactor")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-reactive")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-jdk8")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-protobuf")
    implementation("jakarta.annotation:jakarta.annotation-api")
    implementation("io.micronaut.cache:micronaut-cache-caffeine")
    implementation("io.micronaut.validation:micronaut-validation")
    implementation("io.micronaut:micronaut-runtime")
    implementation("io.micronaut:micronaut-http-server-netty")
    implementation("io.micronaut:micronaut-jackson-databind")
    implementation("io.micronaut:micronaut-http-client")
    implementation("io.micronaut.reactor:micronaut-reactor")
    implementation("io.micronaut.kotlin:micronaut-kotlin-runtime")
    implementation("io.micronaut.kotlin:micronaut-kotlin-extension-functions")
    implementation("io.micronaut.liquibase:micronaut-liquibase")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.apache.commons:commons-lang3")
    implementation("org.postgresql:postgresql")
    implementation("io.micronaut.views:micronaut-views-thymeleaf")
    implementation("org.xhtmlrenderer:flying-saucer-pdf:9.1.22") {
        exclude("org.bouncycastle")
    }
    implementation("org.jsoup:jsoup")
    implementation("org.apache.xmlgraphics:batik-transcoder:1.17")
    implementation("org.apache.xmlgraphics:batik-codec:1.17")
    implementation("org.jfree:jfreechart:1.0.19")
    implementation("org.jfree:org.jfree.svg:5.0.5")
    implementation("com.hazelcast:hazelcast-all:4.2.8")
    implementation("com.h2database:h2")
    implementation("io.r2dbc:r2dbc-h2:0.9.1.RELEASE")
    implementation(project(":qalipsis-factory"))

    runtimeOnly(project(":qalipsis-webapp"))
    runtimeOnly("io.micronaut.sql:micronaut-jdbc-hikari")
    runtimeOnly("io.r2dbc:r2dbc-pool")
    runtimeOnly("org.postgresql:r2dbc-postgresql")

    ksp(platform(project(":qalipsis-dev-platform")))
    ksp("io.micronaut:micronaut-inject-kotlin")
    ksp("io.micronaut.validation:micronaut-validation-processor")
    ksp("io.micronaut:micronaut-graal")
    ksp(project(":qalipsis-api-processors"))
    ksp("io.micronaut.data:micronaut-data-processor")
    ksp("io.micronaut.openapi:micronaut-openapi")

    testImplementation(platform(project(":qalipsis-dev-platform")))
    testImplementation(project(":qalipsis-test"))
    testImplementation("io.micronaut.test:micronaut-test-junit5")
    testImplementation("jakarta.annotation:jakarta.annotation-api")
    testImplementation("io.micronaut:micronaut-runtime")
    testImplementation("io.aeris-consulting:catadioptre-kotlin")
    testImplementation(testFixtures(project(":qalipsis-api-dsl")))
    testImplementation(testFixtures(project(":qalipsis-api-common")))
    testImplementation(testFixtures(project(":qalipsis-runtime")))
    testImplementation(testFixtures(project(":qalipsis-shared")))
    testImplementation("org.testcontainers:testcontainers")

    kspTest(platform(project(":qalipsis-dev-platform")))
    kspTest("io.micronaut:micronaut-inject-kotlin")
    kspTest(project(":qalipsis-api-processors"))
}

