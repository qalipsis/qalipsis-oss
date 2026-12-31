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

val kotlin = "2.4.10"
val kotlinCoroutines = "1.11.0"
val kotlinSerialization = "1.9.0"

val micronaut = "5.2.11"
val klogging = "3.0.5"
val guava = "33.7.2-jre"
val caffeineCache = "3.2.0"
val cuid = "0.1.1"
val cel = "0.15.0"
val re2j = "1.8"
val protobuf = "4.36.2"
val commonsLang = "3.17.0"

val bouncycastle = "1.87"

val mockk = "1.14.13"
val catadioptre = "1.0.0"
val ksp = "2.3.16"
val awaitility = "4.2.2"
val assertk = "0.28.1"

javaPlatform {
    allowDependencies()
}

dependencies {
    // Platform modules.
    // The platform of Micronaut also manages Jackson, Netty, Reactor, Logback, Lettuce, Testcontainers...
    api(platform("io.micronaut.platform:micronaut-platform:${micronaut}"))
    api("org.jetbrains.kotlin:kotlin-stdlib:$kotlin")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:$kotlinCoroutines")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-slf4j:$kotlinCoroutines")

    // Libraries that could be brought by other dependencies and break the compilation or execution.
    api("org.slf4j:slf4j-api")
    api("ch.qos.logback:logback-classic")
    api("ch.qos.logback:logback-core")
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

        // Misc libraries.
        api("com.google.guava:guava:$guava")
        api("com.github.ben-manes.caffeine:caffeine:$caffeineCache")
        api("cool.graph:cuid-java:$cuid")
        api("dev.cel:compiler:$cel")
        api("dev.cel:runtime:$cel")
        api("com.google.re2j:re2j:$re2j")
        api("com.google.protobuf:protobuf-java:$protobuf")
        api("org.apache.commons:commons-lang3:$commonsLang")
        api("org.bouncycastle:bcprov-jdk18on:$bouncycastle")
        api("org.bouncycastle:bcpkix-jdk18on:$bouncycastle")

        // Testing libraries
        api("org.jetbrains.kotlinx:kotlinx-coroutines-debug:$kotlinCoroutines")
        api("org.jetbrains.kotlinx:kotlinx-coroutines-test:$kotlinCoroutines")
        api("io.mockk:mockk:$mockk")
        api("com.willowtreeapps.assertk:assertk:$assertk")
        api("com.willowtreeapps.assertk:assertk-jvm:$assertk")
        api("io.aeris-consulting:catadioptre-kotlin:$catadioptre")
        api("io.aeris-consulting:catadioptre-annotations:$catadioptre")
        api("com.google.devtools.ksp:symbol-processing-api:$ksp")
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