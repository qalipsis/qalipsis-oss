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
pluginManagement {
    plugins {
        kotlin("jvm") version "2.4.10"
        kotlin("kapt") version "2.4.10"
        kotlin("plugin.allopen") version "2.4.10"
        kotlin("plugin.serialization") version "2.4.10"
        kotlin("plugin.noarg") version "2.4.10"
        id("com.google.devtools.ksp") version "2.3.16"
        id("io.aeris-consulting.catadioptre") version "1.0.0"

        id("org.jreleaser") version "1.27.0"
        id("com.github.jk1.dependency-license-report") version "3.1.6"
        id("com.palantir.git-version") version "5.2.0"

        id("com.github.node-gradle.node") version "7.1.0"
        id("org.graalvm.buildtools.native") version "1.1.21"
    }
}

plugins {
    // Provisions the JDK toolchain of the build when it is not installed locally.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "qalipsis-oss"

include(
    ":qalipsis-dev-platform",
    ":qalipsis-api-dev",
    ":qalipsis-api-common",
    ":qalipsis-api-dsl",
    ":qalipsis-api-processors",
    ":qalipsis-api-scenario-descriptor",
    ":qalipsis-test",

    ":qalipsis-shared",
    ":qalipsis-cluster",
    ":qalipsis-head",
    ":qalipsis-factory",
    ":qalipsis-runtime",
    ":qalipsis-scenario-descriptor",
    ":qalipsis-plugin-platform",
    ":qalipsis-native",

    ":qalipsis-webapp",
)

val apiRootDir = rootDir.resolve("api")
val dockerRootDir = rootDir.resolve("docker")

project(":qalipsis-dev-platform").projectDir = apiRootDir.resolve("dev-platform")
project(":qalipsis-api-dev").projectDir = apiRootDir.resolve("api-dev")
project(":qalipsis-api-common").projectDir = apiRootDir.resolve("api-common")
project(":qalipsis-api-dsl").projectDir = apiRootDir.resolve("api-dsl")
project(":qalipsis-api-processors").projectDir = apiRootDir.resolve("api-processors")
project(":qalipsis-api-scenario-descriptor").projectDir = apiRootDir.resolve("api-scenario-descriptor")
project(":qalipsis-test").projectDir = apiRootDir.resolve("test")

project(":qalipsis-shared").projectDir = rootDir.resolve("shared")
project(":qalipsis-cluster").projectDir = rootDir.resolve("cluster")
project(":qalipsis-head").projectDir = rootDir.resolve("head")
project(":qalipsis-factory").projectDir = rootDir.resolve("factory")
project(":qalipsis-runtime").projectDir = rootDir.resolve("runtime")
project(":qalipsis-scenario-descriptor").projectDir = rootDir.resolve("scenario-descriptor")
project(":qalipsis-plugin-platform").projectDir = rootDir.resolve("plugin-platform")

project(":qalipsis-native").projectDir = rootDir.resolve("native")

project(":qalipsis-webapp").projectDir = rootDir.resolve("webapp")