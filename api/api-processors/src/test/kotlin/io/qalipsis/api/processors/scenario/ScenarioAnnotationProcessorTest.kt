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

package io.qalipsis.api.processors.scenario

import assertk.all
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.containsExactly
import assertk.assertions.containsOnly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isLessThan
import assertk.assertions.isNotEmpty
import assertk.assertions.isNotNull
import assertk.assertions.isSameAs
import assertk.assertions.key
import assertk.assertions.matches
import assertk.assertions.prop
import io.micronaut.inject.qualifiers.Qualifiers
import io.mockk.every
import io.mockk.verify
import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.scenario.ScenarioLoader
import io.qalipsis.api.scenario.ScenarioParameter
import io.qalipsis.api.scenario.Secret
import io.qalipsis.test.mockk.relaxedMockk
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.util.Optional
import java.util.function.Supplier

/**
 * @author Eric Jessé
 */
internal class ScenarioAnnotationProcessorTest {

    /**
     * Verified methods are from the class [ScenarioClass].
     */
    @Test
    internal fun `annotated methods should have been listed at compilation time`() {
        val scenariosUrl = this.javaClass.classLoader.getResource("META-INF/services/qalipsis/scenarios")
        Assertions.assertNotNull(scenariosUrl)

        val scenariosDir = File(scenariosUrl!!.toURI())
        val jsonFiles = scenariosDir.listFiles { file -> file.name.endsWith(".json") }!!
            .associate { it.name.removeSuffix(".json") to it.readText(StandardCharsets.UTF_8) }

        Assertions.assertEquals(3, jsonFiles.size)

        // Verify file names correspond to the loader class names.
        assertThat(jsonFiles.keys).containsOnly(
            "io.qalipsis.api.scenariosloader.ScenarioClassKt\$\$aMethodOutsideAClass",
            "io.qalipsis.api.scenariosloader.ScenarioClass\$\$aMethodInsideAClass",
            "io.qalipsis.api.scenariosloader.ScenarioDeclaration\$\$aMethodInsideAnObject"
        )

        // Verify JSON content of each scenario file.
        val outsideAClass = jsonFiles["io.qalipsis.api.scenariosloader.ScenarioClassKt\$\$aMethodOutsideAClass"]!!
        assertThat(outsideAClass).all {
            transform { it.contains(""""name": "a-method-outside-a-class"""") }.isEqualTo(true)
            transform { it.contains(""""description": "Scenario in a file"""") }.isEqualTo(true)
            transform { it.contains(""""version": "0.1"""") }.isEqualTo(true)
            transform { it.contains(""""loader": "io.qalipsis.api.scenariosloader.ScenarioClassKt${'$'}${'$'}aMethodOutsideAClass"""") }.isEqualTo(
                true
            )
        }

        val insideAClass = jsonFiles["io.qalipsis.api.scenariosloader.ScenarioClass\$\$aMethodInsideAClass"]!!
        assertThat(insideAClass).all {
            transform { it.contains(""""name": "a-method-inside-a-class"""") }.isEqualTo(true)
            transform { it.contains(""""description": "Scenario in a class"""") }.isEqualTo(true)
            transform { it.contains(""""version": "0.2.3"""") }.isEqualTo(true)
            transform { it.contains(""""loader": "io.qalipsis.api.scenariosloader.ScenarioClass${'$'}${'$'}aMethodInsideAClass"""") }.isEqualTo(
                true
            )
        }

        val insideAnObject = jsonFiles["io.qalipsis.api.scenariosloader.ScenarioDeclaration\$\$aMethodInsideAnObject"]!!
        assertThat(insideAnObject).all {
            transform { it.contains(""""name": "a-method-inside-an-object"""") }.isEqualTo(true)
            transform { it.contains(""""description": """"") }.isEqualTo(true)
            transform { it.contains(""""version": "1.34"""") }.isEqualTo(true)
            transform { it.contains(""""loader": "io.qalipsis.api.scenariosloader.ScenarioDeclaration${'$'}${'$'}aMethodInsideAnObject"""") }.isEqualTo(
                true
            )
        }
    }

    @Test
    internal fun `should load the annotated scenarios`() {
        // given
        val classToInject: ClassToInject = relaxedMockk()
        val otherClassToInject: OtherClassToInject = relaxedMockk()
        val interfaceToInject: InterfaceToInject = relaxedMockk()
        val injectablesAsList = listOf(classToInject, otherClassToInject)
        val namedInjectablesAsList = listOf(otherClassToInject)

        val injector: Injector = relaxedMockk {
            every { conversionService.convertRequired(eq("10"), eq(Integer.TYPE)) } returns 10
            every {
                conversionService.convertRequired(
                    setOf(classToInject, otherClassToInject),
                    eq(List::class.java)
                )
            } returns injectablesAsList
            every {
                conversionService.convertRequired(
                    setOf(otherClassToInject),
                    eq(List::class.java)
                )
            } returns namedInjectablesAsList

            every { getBean(ClassToInject::class.java) } returns classToInject
            every { getBean(OtherClassToInject::class.java) } returns otherClassToInject
            every { findBean(eq(OtherClassToInject::class.java)) } returns Optional.of(otherClassToInject)
            every {
                getBean(
                    InterfaceToInject::class.java,
                    Qualifiers.byName("myInjectable")
                )
            } returns interfaceToInject
            every { getBeansOfType(InterfaceToInject::class.java) } returns setOf(classToInject, otherClassToInject)
            every { getBeansOfType(InterfaceToInject::class.java, Qualifiers.byName("myInjectable")) } returns setOf(
                otherClassToInject
            )
            every { getRequiredProperty(eq("this-is-a-test"), eq(Duration::class.java)) } returns Duration.ofMillis(123)
            every { getProperty(eq("this-is-another-test"), eq(Integer.TYPE), eq(10)) } returns 5
            every {
                getProperty(
                    eq("this-is-yet-another-test"),
                    eq(String::class.java)
                )
            } returns Optional.of("No value")
            every { getRequiredSecret("this-is-a-secret") } returns Secret("t0k3n")
            every { conversionService.convertRequired(eq("7"), eq(Int::class.javaObjectType)) } returns 7
            every { getProperty(eq("this-is-a-campaign-value"), eq(Int::class.javaObjectType), eq(7)) } returns 7
            every {
                getCampaignProperty("a-method-outside-a-class", "this-is-a-campaign-value", Int::class.javaObjectType)
            } returnsMany listOf(Optional.empty(), Optional.of(12))
            every {
                getCampaignProperty("a-method-outside-a-class", "this-is-an-optional-campaign-value", String::class.java)
            } returnsMany listOf(Optional.empty(), Optional.of("from the campaign"))
            every { getProperty(eq("this-is-an-optional-campaign-value"), eq(String::class.java)) } returns Optional.empty()
        }

        // when
        val beforeLoad = Instant.now()
        val scenariosLoader = createScenariosLoader()
        assertThat(scenariosLoader.associate { it.name to it.parameters }).all {
            key("a-method-outside-a-class").containsExactly(
                ScenarioParameter("this-is-a-test", "duration", required = true, description = "Pause"),
                ScenarioParameter("this-is-another-test", "integer", required = false, defaultValue = "10"),
                ScenarioParameter("this-is-yet-another-test", "string", required = false),
                ScenarioParameter("this-is-a-secret", "string", required = true, description = "Token", secret = true),
                ScenarioParameter("this-is-a-campaign-value", "integer", required = false, defaultValue = "7"),
                ScenarioParameter("this-is-an-optional-campaign-value", "string", required = false)
            )
            // The constructor and the function declare the same parameters.
            key("a-method-inside-a-class").containsExactly(
                ScenarioParameter("this-is-a-test", "duration", required = true),
                ScenarioParameter("this-is-another-test", "integer", required = false, defaultValue = "10"),
                ScenarioParameter("this-is-yet-another-test", "string", required = false)
            )
        }
        scenariosLoader.forEach { scenariosProvider ->
            assertThat(scenariosProvider).all {
                prop(ScenarioLoader::name).isNotNull().matches(Regex("^[-0-9a-z]+$"))
                prop(ScenarioLoader::version).isNotNull().isNotEmpty()
                prop(ScenarioLoader::builtAt).isLessThan(beforeLoad)
            }

            // Trigger the loading of the scenario.
            scenariosProvider.load(injector)
        }

        assertThat(injectedForMethodOutsideAClass).all {
            key("classToInject").isSameAs(classToInject)
            key("mayBeOtherClassToInject").isNotNull().isInstanceOf(Optional::class.java).transform { it.get() }
                .isSameAs(otherClassToInject)
            key("injectables").isSameAs(injectablesAsList)
            key("namedInjectables").isSameAs(namedInjectablesAsList)
            key("property").isEqualTo(Duration.ofMillis(123))
            key("propertyWithDefaultValue").isEqualTo(5)
            key("mayBeProperty").isNotNull().isInstanceOf(Optional::class.java).transform { it.get() }
                .isEqualTo("No value")
        }
        // The secret is only read when it is used, while the campaign runs.
        verify(exactly = 0) { injector.getRequiredSecret(any()) }
        assertThat((injectedForMethodOutsideAClass["secret"] as Secret).value).isEqualTo("t0k3n")
        verify(exactly = 1) { injector.getRequiredSecret("this-is-a-secret") }
        // The values of the campaign are read each time they are used, the value of the factory otherwise.
        val campaignValue = injectedForMethodOutsideAClass["campaignValue"] as Supplier<*>
        assertThat(campaignValue.get()).isEqualTo(7)
        assertThat(campaignValue.get()).isEqualTo(12)
        val mayBeCampaignValue = injectedForMethodOutsideAClass["mayBeCampaignValue"] as Supplier<*>
        assertThat(mayBeCampaignValue.get()).isEqualTo(Optional.empty<String>())
        assertThat(mayBeCampaignValue.get()).isEqualTo(Optional.of("from the campaign"))

        assertThat(injectedIntoConstructor).all {
            key("classToInject").isSameAs(classToInject)
            key("mayBeOtherClassToInject").isNotNull().isInstanceOf(Optional::class.java).transform { it.get() }
                .isSameAs(otherClassToInject)
            key("injectables").isSameAs(injectablesAsList)
            key("namedInjectables").isSameAs(namedInjectablesAsList)
            key("property").isEqualTo(Duration.ofMillis(123))
            key("propertyWithDefaultValue").isEqualTo(5)
            key("mayBeProperty").isNotNull().isInstanceOf(Optional::class.java).transform { it.get() }
                .isEqualTo("No value")
        }

        assertThat(injectedIntoScenarioOfClass).all {
            key("classToInject").isSameAs(classToInject)
            key("mayBeOtherClassToInject").isNotNull().isInstanceOf(Optional::class.java).transform { it.get() }
                .isSameAs(otherClassToInject)
            key("injectables").isSameAs(injectablesAsList)
            key("namedInjectables").isSameAs(namedInjectablesAsList)
            key("property").isEqualTo(Duration.ofMillis(123))
            key("propertyWithDefaultValue").isEqualTo(5)
            key("mayBeProperty").isNotNull().isInstanceOf(Optional::class.java).transform { it.get() }
                .isEqualTo("No value")
        }

        assertThat(injectedIntoScenarioOfObject).all {
            key("classToInject").isSameAs(classToInject)
            key("mayBeOtherClassToInject").isNotNull().isInstanceOf(Optional::class.java).transform { it.get() }
                .isSameAs(otherClassToInject)
            key("injectables").isSameAs(injectablesAsList)
            key("namedInjectables").isSameAs(namedInjectablesAsList)
            key("property").isEqualTo(Duration.ofMillis(123))
            key("propertyWithDefaultValue").isEqualTo(5)
            key("mayBeProperty").isNotNull().isInstanceOf(Optional::class.java).transform { it.get() }
                .isEqualTo("No value")
        }
    }

    /**
     * Loads the scenarios and inject the relevant resources.
     */
    private fun createScenariosLoader(): Collection<ScenarioLoader> {
        val scenariosUrl = this.javaClass.classLoader.getResource("META-INF/services/qalipsis/scenarios")!!
        val scenariosDir = File(scenariosUrl.toURI())
        return scenariosDir.listFiles { file -> file.name.endsWith(".json") }!!
            .map { file ->
                val loaderClass = file.name.removeSuffix(".json")
                Class.forName(loaderClass).getConstructor().newInstance() as ScenarioLoader
            }
    }
}
