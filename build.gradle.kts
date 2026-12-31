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

import groovy.lang.Closure
import org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED
import org.gradle.api.tasks.testing.logging.TestLogEvent.PASSED
import org.gradle.api.tasks.testing.logging.TestLogEvent.SKIPPED
import org.gradle.api.tasks.testing.logging.TestLogEvent.STANDARD_ERROR
import org.jetbrains.kotlin.gradle.plugin.extraProperties
import org.jreleaser.model.Active
import org.jreleaser.model.Signing
import org.jreleaser.model.api.deploy.maven.MavenCentralMavenDeployer


plugins {
    idea
    kotlin("jvm")
    kotlin("kapt")
    kotlin("plugin.allopen")
    kotlin("plugin.serialization")
    kotlin("plugin.noarg")
    id("com.google.devtools.ksp") apply false
    `maven-publish`
    id("org.jreleaser")
    id("com.github.jk1.dependency-license-report")
    id("com.palantir.git-version")
}

// KAPT only runs the processors of Micronaut in the JVM of Gradle when it is the one of the toolchain: in a worker
// process, the JavaParser embedded in Gradle hides the one required by Micronaut.
check(JavaVersion.current() >= JavaVersion.VERSION_25) {
    "Gradle has to run with Java 25 or later to build QALIPSIS, but it runs with Java ${JavaVersion.current()}"
}

description = "QALIPSIS OSS"

/**
 * Annotations of the classes opened by the plugin all-open, to make the AOP of Micronaut possible.
 */
val openAnnotations = listOf(
    "io.micronaut.aop.Around",
    "jakarta.inject.Singleton",
    "io.micronaut.context.annotation.Factory",
    "io.micronaut.context.annotation.Bean",
    "io.micronaut.validation.Validated",
    "io.qalipsis.api.annotations.StepConverter",
    "io.qalipsis.api.annotations.StepDecorator",
    "io.qalipsis.api.annotations.PluginComponent",
    "io.qalipsis.api.annotations.Spec",
    "org.openjdk.jmh.annotations.State"
)

/**
 * Modules distributed under the Apache License 2.0: the API and build-time surface consumed by
 * scenario and plugin authors. All the other modules, required at runtime only, remain under the AGPL 3.0.
 */
val apacheLicensedModules = setOf(
    "qalipsis-dev-platform",
    "qalipsis-api-dev",
    "qalipsis-api-dsl",
    "qalipsis-api-common",
    "qalipsis-api-processors",
    "qalipsis-api-scenario-descriptor",
    "qalipsis-test",
    "qalipsis-plugin-platform",
)

/**
 * Applies the license matching the tier of [project] to the generated POM: Apache 2.0 for the API surface,
 * a dual license — AGPL 3.0 or commercial, at the licensee's choice — for the runtime modules.
 */
fun MavenPom.configureLicense(project: Project) = licenses {
    if (project.name in apacheLicensedModules) {
        license {
            name.set("Apache License, Version 2.0 (Apache-2.0)")
            url.set("https://opensource.org/license/apache-2-0")
        }
    } else {
        license {
            name.set("GNU AFFERO GENERAL PUBLIC LICENSE, Version 3 (AGPL-3.0)")
            url.set("http://opensource.org/licenses/AGPL-3.0")
            comments.set("Dual-licensed: AGPL-3.0-or-later, or the QALIPSIS commercial license, at your option.")
        }
        license {
            name.set("QALIPSIS Commercial License")
            url.set("https://github.com/qalipsis/qalipsis-oss/blob/main/LICENSE-COMMERCIAL.md")
            comments.set("Dual-licensed: AGPL-3.0-or-later, or the QALIPSIS commercial license, at your option.")
        }
    }
}

repositories {
    mavenLocal()
    mavenCentral()
}

licenseReport {
    renderers = arrayOf<com.github.jk1.license.render.ReportRenderer>(
        com.github.jk1.license.render.InventoryHtmlReportRenderer(
            "report.html",
            "Qalipsis OSS"
        )
    )
    // The Apache-licensed modules are verified by their own stricter report, see configureApacheLicenseReport.
    projects = (listOf(project) + subprojects).filterNot { it.name in apacheLicensedModules }.toTypedArray()
    allowedLicensesFile = File("$projectDir/build-config/allowed-licenses.json")
    filters =
        arrayOf<com.github.jk1.license.filter.DependencyFilter>(com.github.jk1.license.filter.LicenseBundleNormalizer())
}

tasks.withType<Wrapper> {
    distributionType = Wrapper.DistributionType.BIN
    gradleVersion = "9.9.4"
}

val testNumCpuCore = project.findProperty("testNumCpuCore") as String?

@Suppress("UNCHECKED_CAST")
val versionDetails = extra["versionDetails"] as Closure<com.palantir.gradle.gitversion.VersionDetails>
val currentGitBranch = versionDetails().branchName ?: ""
if (currentGitBranch != "main") {
    project.logger.lifecycle("Maven Central deploy disabled for branch '${currentGitBranch}' in ${project.name}")
}

jreleaser {
    gitRootSearch.set(true)

    release {
        // One least one enabled release provider is mandatory, so let's use Github and disable
        // all the options.
        github {
            skipRelease.set(true)
            skipTag.set(true)
            uploadAssets.set(Active.NEVER)
            token.set("dummy")
        }
    }

    val enableSign = !extraProperties.has("qalipsis.sign") || extraProperties.get("qalipsis.sign") != "false"
    if (enableSign) {
        signing {
            active.set(Active.ALWAYS)
            mode.set(Signing.Mode.MEMORY)
            armored = true
        }
    }

    deploy {
        maven {
            mavenCentral {
                register("qalipsis-releases") {
                    active.set(if (currentGitBranch == "main") Active.RELEASE_PRERELEASE else Active.NEVER)
                    namespace.set("io.qalipsis")
                    applyMavenCentralRules.set(true)
                    stage.set(MavenCentralMavenDeployer.Stage.UPLOAD)
                    stagingRepository(layout.buildDirectory.dir("staging-deploy").get().asFile.path)
                }
            }
            nexus2 {
                register("qalipsis-snapshots") {
                    active.set(Active.SNAPSHOT)
                    // Here we are using our own repository, because the maven central snapshot repo
                    // is too often not available.
                    url.set("https://maven.qalipsis.com/repository/oss-snapshots/")
                    snapshotUrl.set("https://maven.qalipsis.com/repository/oss-snapshots/")
                    applyMavenCentralRules.set(true)
                    verifyPom.set(true)
                    snapshotSupported.set(true)
                    closeRepository.set(true)
                    releaseRepository.set(true)
                    stagingRepository(layout.buildDirectory.dir("staging-deploy").get().asFile.path)
                }
            }
        }
    }
}

allprojects {
    group = "io.qalipsis"
    version = File(rootDir, "project.version").readText().trim()

    apply(plugin = "maven-publish")
    apply(plugin = "com.palantir.git-version")

    repositories {
        mavenLocal()
        if (version.toString().endsWith("-SNAPSHOT")) {
            maven {
                name = "Central Portal Snapshots"
                url = uri("https://central.sonatype.com/repository/maven-snapshots")
                content {
                    includeGroup("io.qalipsis")
                }
            }
        }
        mavenCentral()
    }

    // https://jreleaser.org/guide/latest/examples/maven/maven-central.html#_gradle
    publishing {
        repositories {
            maven {
                // Local repository to store the artifacts before they are released by JReleaser.
                name = "PreRelease"
                setUrl(rootProject.layout.buildDirectory.dir("staging-deploy"))
            }
        }
    }

    if (isNotPlatform()) {
        configureNotPlatform()
    }

    // TODO Disable if offline.
    configurations.configureEach {
        resolutionStrategy.cacheChangingModulesFor(0, TimeUnit.SECONDS)
        resolutionStrategy.cacheDynamicVersionsFor(0, TimeUnit.SECONDS)
    }
    // TODO Add the --write-locks flag to the release process.
    if (!version.toString().endsWith("-SNAPSHOT")) {
        dependencyLocking.lockAllConfigurations()
    }
}
/**
 * Verifies whether a Gradle project is a Java platform module.
 */
fun Project.isNotPlatform() = !name.contains("platform")

/**
 * Verifies the dependencies of a module distributed under the Apache License 2.0 against the dedicated
 * allowed licenses of `api/build-config`, which forbids the copyleft licenses tolerated by the AGPL modules.
 */
fun Project.configureApacheLicenseReport() {
    val allowedLicenses = File(rootDir, "api/build-config/allowed-licenses.json")
    apply(plugin = "com.github.jk1.dependency-license-report")
    configure<com.github.jk1.license.LicenseReportExtension> {
        projects = arrayOf(this@configureApacheLicenseReport)
        allowedLicensesFile = allowedLicenses
        renderers = arrayOf<com.github.jk1.license.render.ReportRenderer>(
            com.github.jk1.license.render.InventoryHtmlReportRenderer("report.html", project.name)
        )
        filters =
            arrayOf<com.github.jk1.license.filter.DependencyFilter>(com.github.jk1.license.filter.LicenseBundleNormalizer())
    }
    // The plugin does not declare the file as an input, hence an edited list would leave the check up-to-date.
    tasks.named("checkLicense") {
        inputs.file(allowedLicenses).withPropertyName("allowedLicensesFile")
    }
}

/**
 * Applies the configuration for non-platform modules.
 */
fun Project.configureNotPlatform() {
    apply(plugin = "org.jetbrains.kotlin.jvm")

    kotlin {
        javaToolchains {
            jvmToolchain(25)
        }
    }

    java {
        withJavadocJar()
        withSourcesJar()
    }

    // Since Gradle 9, the JUnit Platform launcher is no longer provided by Gradle.
    dependencies {
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    val project = this
    tasks {
        withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile> {
            compilerOptions {
                javaParameters = true
                freeCompilerArgs.addAll(
                    "-opt-in=kotlin.RequiresOptIn",
                    "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
                    "-opt-in=kotlinx.coroutines.ObsoleteCoroutinesApi",
                    "-Xemit-jvm-type-annotations"
                )
            }
        }

        @Suppress("UNCHECKED_CAST")
        val versionDetails = extra["versionDetails"] as groovy.lang.Closure<com.palantir.gradle.gitversion.VersionDetails>
        val gitDetails = versionDetails()
        val replacedPropertiesInResources = mapOf(
            "project.version" to project.version,
            "git.commit" to gitDetails.gitHash,
            "git.branch" to (gitDetails.branchName ?: "<Unknown>")
        )
        withType<ProcessResources> {
            // The tokens are not tracked by the filter: without declaring them as inputs, the task stays up-to-date
            // (or is restored from the build cache) when they change, leaving resources with stale values.
            inputs.properties(replacedPropertiesInResources.mapValues { it.value.toString() })
            filter<org.apache.tools.ant.filters.ReplaceTokens>("tokens" to replacedPropertiesInResources)
        }

        named<Test>("test") {
            ignoreFailures = System.getProperty("ignoreUnitTestFailures", "false").toBoolean()
            exclude("**/*IntegrationTest*", "**/*IntegrationTest$*")
        }

        val integrationTest = register<Test>("integrationTest") {
            // Since Gradle 9, a test task registered by the build no longer takes the classes of the test source set by default.
            testClassesDirs = project.the<SourceSetContainer>()["test"].output.classesDirs
            classpath = project.the<SourceSetContainer>()["test"].runtimeClasspath
            this.group = "verification"
            ignoreFailures = System.getProperty("ignoreIntegrationTestFailures", "false").toBoolean()
            include("**/*IntegrationTest*", "**/*IntegrationTest$*", "**/*IntegrationTest.**")
        }
        named("check") {
            dependsOn(integrationTest)
        }

        // Enable the plugin after the creation of the integration test to auto-configure it.
        apply(plugin = "jacoco")

        named<JacocoReport>("jacocoTestReport") {
            reports {
                html.required.set(true)
                html.outputLocation.set(layout.buildDirectory.dir("reports/coverage"))
            }
        }

        if (!project.file("src/main/kotlin").isDirectory && project.name != "qalipsis-webapp") {
            project.logger.lifecycle("Disabling publish for ${project.name}")
            withType<AbstractPublishToMaven> {
                enabled = false
            }
        }

        withType<Test> {
            // The test tasks filter the test classes by name: a module may have none of a kind.
            failOnNoDiscoveredTests = false
            // The benchmarks are not instrumented, to not distort their measures and profiles.
            if (listOf("QALIPSIS_METERS_BENCHMARK", "QALIPSIS_STEPS_BENCHMARK").any { System.getenv(it) == "true" }) {
                doFirst { extensions.findByType<JacocoTaskExtension>()?.isEnabled = false }
            }
            // Runs the tests with a specific JDK, for instance a native one when the toolchain is emulated.
            System.getenv("QALIPSIS_TEST_JAVA_HOME")?.takeIf { it.isNotBlank() }?.let { javaHome ->
                executable = "$javaHome/bin/java"
            }
            // Simulates the execution of the tests with a given number of CPUs.
            if (!testNumCpuCore.isNullOrBlank()) {
                project.logger.lifecycle("Running tests of ${project.name} with $testNumCpuCore cores")
                jvmArgs("-XX:ActiveProcessorCount=$testNumCpuCore")
            }
            useJUnitPlatform()
            testLogging {
                events(FAILED, STANDARD_ERROR)
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL

                debug {
                    events(*org.gradle.api.tasks.testing.logging.TestLogEvent.values())
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                }

                info {
                    events(FAILED, SKIPPED, PASSED, STANDARD_ERROR)
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                }
            }
        }

        if (project.plugins.hasPlugin("java-test-fixtures")) {
            artifacts {
                archives(findByName("testFixturesSources") as Jar)
                archives(findByName("testFixturesJavadoc") as Jar)
                archives(findByName("testFixturesJar") as Jar)
            }
        }
    }

    pluginManager.withPlugin("org.jetbrains.kotlin.kapt") {
        configure<org.jetbrains.kotlin.gradle.plugin.KaptExtension> {
            arguments {
                arg(
                    "configuration.reference.output.dir",
                    "${project.layout.buildDirectory.get().asFile}/docs/configuration"
                )
                arg(
                    "configuration.reference.resources.dir",
                    "${projectDir}/src/main/resources"
                )
            }
        }
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.plugin.allopen") {
        configure<org.jetbrains.kotlin.allopen.gradle.AllOpenExtension> {
            annotations(openAnnotations)
        }
    }
    pluginManager.withPlugin("com.google.devtools.ksp") {
        // As with KAPT, the processors of the main sources also process the tests and test fixtures.
        configurations.matching { it.name == "kspTest" || it.name == "kspTestFixtures" }.configureEach {
            extendsFrom(configurations["ksp"])
        }
        // The reference of the configuration only documents the main sources, not the ones of the tests.
        tasks.withType<com.google.devtools.ksp.gradle.KspAATask>().matching { it.name == "kspKotlin" }.configureEach {
            val outputDir = project.layout.buildDirectory.dir("docs/configuration").get().asFile
            val resourcesDir = project.layout.projectDirectory.dir("src/main/resources").asFile
            commandLineArgumentProviders.add(CommandLineArgumentProvider {
                listOf("configuration.reference.output.dir=$outputDir", "configuration.reference.resources.dir=$resourcesDir")
            })
        }
        configure<com.google.devtools.ksp.gradle.KspExtension> {
            // Micronaut does not see the classes opened by the plugin all-open, unless it knows their annotations.
            arg("kotlin.allopen.annotations", openAnnotations.joinToString("|"))
        }
    }

    if (project.name in apacheLicensedModules) {
        configureApacheLicenseReport()
    }

    project.afterEvaluate {
        publishing {
            publications {
                create<MavenPublication>("maven") {
                    from(components["java"])
                    pom {

                        name.set(this@configureNotPlatform.name)
                        description.set(this@configureNotPlatform.description)

                        url.set("https://qalipsis.io")
                        configureLicense(this@configureNotPlatform)
                        developers {
                            developer {
                                id.set("ericjesse")
                                name.set("Eric Jessé")
                            }
                        }
                        scm {
                            connection.set("scm:git:https://github.com/qalipsis/qalipsis-oss.git")
                            url.set("https://github.com/qalipsis/qalipsis-oss.git/")
                        }
                    }
                }
            }
        }
    }
}
tasks.register("displayVersion") {
    group = "help"
    description = "Displays the current version of QALIPSIS"
    doLast {
        logger.lifecycle("Project version: ${project.version}")
    }
}


val allTestTasks = subprojects.flatMap { p ->
    val testTasks = mutableListOf<Test>()
    (p.tasks.findByName("test") as Test?)?.apply {
        testTasks.add(this)
    }
    (p.tasks.findByName("integrationTest") as Test?)?.apply {
        testTasks.add(this)
    }
    testTasks
}

tasks.register("aggregatedTestReport", TestReport::class) {
    group = "documentation"
    description = "Create an aggregated test report"

    destinationDirectory.set(project.layout.buildDirectory.dir("reports/tests"))
    testResults.from(*(allTestTasks.toTypedArray()))
    dependsOn.clear()
}

val allCoverageTasks = subprojects.flatMap { p ->
    p.tasks.withType(JacocoReport::class.java)
}

tasks.register("aggregatedCoverageReport", JacocoReport::class) {
    group = "documentation"
    description = "Create an aggregated coverage report"

    sourceDirectories.from.addAll(allCoverageTasks.map { it.sourceDirectories })
    classDirectories.from.addAll(allCoverageTasks.map { it.classDirectories })
    executionData.from.addAll(allCoverageTasks.map { it.executionData })
    reports {
        html.required.set(true)
        html.outputLocation.set(layout.buildDirectory.dir("reports/coverage"))
    }
}

