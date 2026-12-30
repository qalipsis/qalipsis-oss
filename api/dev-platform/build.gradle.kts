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
    `java-platform`
}

description = "Platform for QALIPSIS Core modules"

val kotlin = "2.3.21"
val kotlinCoroutines = "1.10.2"
val kotlinSerialization = "1.9.0"

val micronaut = "3.9.7"
val micronautViews = "3.8.2"
val jackson = "2.18.4"
val klogging = "3.0.5"
val logback = "1.4.14"
val guava = "33.7.2-jre"
val caffeineCache = "3.2.0"
val cuid = "0.1.1"
val cel = "0.15.0"
val re2j = "1.8"
val protobuf = "4.36.2"
val commonsLang = "3.17.0"

val reactor = "2023.0.19"
val lettuce = "6.8.2.RELEASE"
val netty = "4.2.1.Final"
val bouncycastle = "1.70"
val postgresqlDriver = "42.3.1"

val testContainers = "2.0.3"
val mockk = "1.14.13"
val catadioptre = "0.6.3"
val awaitility = "4.2.2"
val assertk = "0.28.1"
val jsonSchemaValidator = "1.5.7"

javaPlatform {
    allowDependencies()
}

dependencies {
    // Platform modules.
    api(platform("io.micronaut:micronaut-bom:${micronaut}"))
    api(platform("io.micronaut.views:micronaut-views-bom:${micronautViews}"))
    api(platform("com.fasterxml.jackson:jackson-bom:$jackson"))
    api(platform("org.testcontainers:testcontainers-bom:$testContainers"))
    api(platform("io.netty:netty-bom:$netty"))
    api(platform("io.projectreactor:reactor-bom:$reactor"))
    api("org.jetbrains.kotlin:kotlin-stdlib:$kotlin")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:$kotlinCoroutines")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-slf4j:$kotlinCoroutines")

    // Libraries that could be brought by other dependencies and break the compilation or execution.
    api("org.slf4j:slf4j-api")
    api("ch.qos.logback:logback-classic:$logback")
    api("ch.qos.logback:logback-core:$logback")
    api("io.github.microutils:kotlin-logging-jvm:$klogging")

    constraints {
        // Platform modules.
        api("org.jetbrains.kotlin:kotlin-reflect:$kotlin")
        api("org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:$kotlinSerialization")
        api("org.jetbrains.kotlinx:kotlinx-serialization-json:$kotlinSerialization")
        api("org.jetbrains.kotlinx:kotlinx-serialization-protobuf:$kotlinSerialization")
        api("org.jetbrains.kotlinx:kotlinx-coroutines-reactive:$kotlinCoroutines")
        api("org.jetbrains.kotlinx:kotlinx-coroutines-reactor:$kotlinCoroutines")
        api("org.jetbrains.kotlinx:kotlinx-coroutines-jdk8:$kotlinCoroutines")
        api("org.jetbrains.kotlinx:kotlinx-coroutines-jdk9:$kotlinCoroutines")

        // Redis client, more recent than the one of Micronaut, to support the sharded Pub/Sub.
        api("io.lettuce:lettuce-core:$lettuce")

        // Misc libraries.
        api("com.google.guava:guava:$guava")
        api("com.github.ben-manes.caffeine:caffeine:$caffeineCache")
        api("org.postgresql:postgresql:$postgresqlDriver")
        api("cool.graph:cuid-java:$cuid")
        api("dev.cel:compiler:$cel")
        api("dev.cel:runtime:$cel")
        api("com.google.re2j:re2j:$re2j")
        api("com.google.protobuf:protobuf-java:$protobuf")
        api("org.apache.commons:commons-lang3:$commonsLang")
        api("org.bouncycastle:bcprov-jdk15on:$bouncycastle")
        api("org.bouncycastle:bcprov-ext-jdk15on:$bouncycastle")
        api("org.bouncycastle:bcpkix-jdk15on:$bouncycastle")

        // Testing libraries
        api("org.jetbrains.kotlinx:kotlinx-coroutines-debug:$kotlinCoroutines")
        api("org.jetbrains.kotlinx:kotlinx-coroutines-test:$kotlinCoroutines")
        api("io.mockk:mockk:$mockk")
        api("com.willowtreeapps.assertk:assertk:$assertk")
        api("com.willowtreeapps.assertk:assertk-jvm:$assertk")
        api("io.aeris-consulting:catadioptre-kotlin:$catadioptre")
        api("com.networknt:json-schema-validator:$jsonSchemaValidator")
        api("io.aeris-consulting:catadioptre-annotations:$catadioptre")
        api("org.awaitility:awaitility-kotlin:$awaitility")
    }
}

publishing {
    publications {
        create<MavenPublication>("qalipsisDevPlatform") {
            from(components["javaPlatform"])
            pom {
                name.set(project.name)
                description.set(project.description)
                url.set("https://qalipsis.io")
                licenses {
                    license {
                        name.set("Apache License, Version 2.0 (Apache-2.0)")
                        url.set("https://opensource.org/license/apache-2-0")
                    }
                }
                developers {
                    developer {
                        id.set("ericjesse")
                        name.set("Eric Jessé")
                    }
                }
                scm {
                    connection.set("scm:git:https://github.com/qalipsis/qalipsis-api.git")
                    url.set("https://github.com/qalipsis/qalipsis-api.git/")
                }
            }
        }
    }
}