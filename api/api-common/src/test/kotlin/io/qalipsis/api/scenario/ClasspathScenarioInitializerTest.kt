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

package io.qalipsis.api.scenario

import assertk.all
import assertk.assertThat
import assertk.assertions.containsOnly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import assertk.assertions.prop
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.assertThrows
import java.time.Instant

internal class ClasspathScenarioInitializerTest {

    @Test
    fun `given a scenario called by a generated loader when searching the declaring package then the package of the scenario is returned`() {
        val callers = listOf(
            "io.qalipsis.api.scenario.ClasspathScenarioInitializer",
            "io.qalipsis.api.scenario.ScenarioSpecificationKt",
            "com.acme.scenarios.MyScenario\$Nested",
            "io.qalipsis.api.scenariosloader.MyScenario\$\$myScenario",
            "io.qalipsis.api.scenario.ClasspathScenarioInitializer\$Companion"
        )

        assertThat(ClasspathScenarioInitializer.findScenarioDeclaringPackage(callers)).isEqualTo("com.acme.scenarios")
    }

    @Test
    fun `given no generated loader in the call stack when searching the declaring package then nothing is returned`() {
        val callers = listOf("io.qalipsis.api.scenario.ScenarioSpecificationKt", "com.acme.scenarios.MyScenario")

        assertThat(ClasspathScenarioInitializer.findScenarioDeclaringPackage(callers)).isNull()
    }

    @Test
    fun `given a scenario in the root package when searching the declaring package then nothing is returned`() {
        val callers = listOf("MyScenario", "io.qalipsis.api.scenariosloader.MyScenario\$\$myScenario")

        assertThat(ClasspathScenarioInitializer.findScenarioDeclaringPackage(callers)).isNull()
    }

    @Test
    fun `given a declared provider when loading all the scenarios then its scenarios are loaded`() {
        val scenarios = ClasspathScenarioInitializer.reload(injector(), null)

        assertThat(scenarios.keys).containsOnly("provided-1", "provided-2")
        assertThat(scenarios["provided-1"]).isNotNull().all {
            prop(ConfiguredScenarioSpecification::description).isEqualTo("Description of provided-1")
            prop(ConfiguredScenarioSpecification::version).isEqualTo("1.2")
            prop(ConfiguredScenarioSpecification::builtAt).isEqualTo(Instant.EPOCH)
        }
    }

    @Test
    fun `given a declared provider when loading with selectors then only the matching scenarios are loaded`() {
        assertThat(ClasspathScenarioInitializer.reload(injector(), "provided-2").keys).containsOnly("provided-2")
        assertThat(ClasspathScenarioInitializer.reload(injector(), "*-1,other").keys).containsOnly("provided-1")
    }

    @Test
    @Timeout(5)
    fun `given a scenario failing to load when loading again then the other scenarios are loaded`() {
        failure = IllegalStateException("Not valid")
        assertThrows<IllegalStateException> { ClasspathScenarioInitializer.reload(injector(), "provided-1") }

        failure = null
        assertThat(ClasspathScenarioInitializer.reload(injector(), "provided-1").keys).containsOnly("provided-1")
    }

    @Test
    fun `given a name used by two loaders when indexing then it fails with both origins`() {
        val loaders = mapOf<ScenarioLoader, String>(
            TestLoader("a") to "first origin",
            TestLoader("b") to "second origin",
            TestLoader("a") to "third origin"
        )

        val exception = assertThrows<IllegalArgumentException> { ClasspathScenarioInitializer.indexByName(loaders) }

        assertThat(exception.message).isEqualTo("The scenario a is declared several times: first origin, third origin")
    }

    @Test
    fun `given the classpath disabled when reading the configuration then it is disabled`() {
        assertThat(ClasspathScenarioInitializer.isClasspathEnabled(injector())).isTrue()
        assertThat(ClasspathScenarioInitializer.isClasspathEnabled(injector(classpathEnabled = false))).isFalse()
    }

    private fun injector(classpathEnabled: Boolean = true): Injector = mockk {
        every {
            getProperty(ClasspathScenarioInitializer.CLASSPATH_ENABLED_PROPERTY, Boolean::class.java, true)
        } returns classpathEnabled
    }

    class TestLoaderProvider : ScenarioLoaderProvider {

        override fun loaders(injector: Injector): Collection<ScenarioLoader> = listOf(TestLoader("provided-1"), TestLoader("provided-2"))
    }

    private class TestLoader(override val name: String) : ScenarioLoader {

        override val description = "Description of $name"

        override val version = "1.2"

        override val builtAt: Instant = Instant.EPOCH

        override fun load(injector: Injector) {
            failure?.let { throw it }
            scenario { }
        }
    }

    private companion object {
        var failure: Exception? = null
    }
}
