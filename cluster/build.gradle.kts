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
}

description = "QALIPSIS shared library for the services implied in an advanced cluster"

dependencies {
    api(platform(project(":qalipsis-dev-platform")))

    implementation(project(":qalipsis-api-dev"))

    compileOnly("io.swagger.core.v3:swagger-annotations")
    compileOnly("com.fasterxml.jackson.core:jackson-annotations")
    compileOnly("io.micronaut:micronaut-core")
    compileOnly("io.micronaut:micronaut-http-server-netty")
    compileOnly("io.micronaut:micronaut-inject-java")
    compileOnly("io.micronaut.validation:micronaut-validation")

    ksp(platform(project(":qalipsis-dev-platform")))
    ksp("io.micronaut:micronaut-inject-kotlin")
    ksp("io.micronaut.validation:micronaut-validation-processor")
    ksp("io.micronaut:micronaut-graal")

}

