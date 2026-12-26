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

package io.qalipsis.core.scenario.descriptor.configuration

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.micronaut.context.ApplicationContext
import io.mockk.every
import io.mockk.mockk
import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.scenario.descriptor.DescriptorException
import io.qalipsis.api.scenario.descriptor.configuration.Secret
import io.qalipsis.api.scenario.descriptor.configuration.SecretResolver
import io.qalipsis.core.redaction.SecretRedactor
import io.qalipsis.core.scenario.descriptor.loader.DescriptorParser
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.io.File
import java.time.Duration

internal class DeclaredScenarioConfigurationTest {

    @TempDir
    lateinit var directory: File

    private lateinit var context: ApplicationContext

    @AfterEach
    internal fun tearDown() {
        context.close()
        SecretRedactor.clear()
    }

    @Test
    internal fun `should read the properties with the declared types and defaults`() {
        val configuration = configuration(
            """
            target.url: http://default
            load.minions: { type: Integer, default: 100 }
            load.ratio: { type: decimal, default: 1 }
            debug: { type: boolean }
            pause: { type: duration, default: 500ms, description: Pause between the orders }
            shop.version: { default: 1.10 }
            """, "load.minions" to 20, "debug" to "true", "other.key" to 5, "shop.mainUrl" to "http://shop"
        )
        configuration.verify()

        assertThat(configuration.property("target.url")).isEqualTo("http://default")
        assertThat(configuration.property("load.minions")).isEqualTo(20L)
        assertThat(configuration.property("load.ratio")).isEqualTo(1.0)
        assertThat(configuration.property("debug")).isEqualTo(true)
        assertThat(configuration.property("pause")).isEqualTo(Duration.ofMillis(500))
        assertThat(configuration.property("shop.version")).isEqualTo("1.10")
        // Not declared.
        assertThat(configuration.property("other.key")).isEqualTo("5")
        assertThat(configuration.property("missing")).isNull()
        // Same rule as for the annotation @Property: the names are in kebab-case.
        assertThat(configuration.property("shop.main-url")).isEqualTo("http://shop")
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|', quoteCharacter = '`', value = [
            "region:                                  | 1:1: The configuration property 'region' is required, but is not set",
            "token: { secret: true }                  | 1:1: The secret 'token' is required, but is not set",
            "load: { type: integer }                  | 1:1: The value of the configuration property 'load' is not a valid integer",
            "a: { type: integer, default: abc }       | 1:30: The value 'abc' is not a valid integer",
            "a: { type: number }                      | 1:12: The type 'number' is unknown, expected: string, integer, decimal, boolean, duration",
            "token: { secret: true, default: abc }    | 1:24: The property 'default' is not supported for a secret",
            "a: { secret: maybe }                     | 1:14: The value 'maybe' is not a valid Boolean",
            "a: { defaults: 1 }                       | 1:6: The property 'defaults' is unknown, expected: type, default, description, secret"
        ]
    )
    internal fun `should locate the errors of the declared properties`(source: String, message: String) {
        val error = assertThrows<DescriptorException> { configuration(source, "load" to "heavy").verify() }

        assertThat(error.message).isEqualTo("test.yaml:$message")
    }

    @Test
    internal fun `should read the values of the campaign before the other sources`() {
        val configuration = configuration(
            """
            target.url: http://default
            load.minions: { type: integer, default: 100 }
            """, "load.minions" to 20, "target.url" to "http://properties",
            overrides = mapOf("load.minions" to "300", "other.key" to "campaign")
        )
        configuration.verify()

        assertThat(configuration.property("load.minions")).isEqualTo(300L)
        assertThat(configuration.property("target.url")).isEqualTo("http://properties")
        assertThat(configuration.property("other.key")).isEqualTo("campaign")
    }

    @Test
    internal fun `should refuse a value of the campaign for a secret`() {
        val configuration = configuration(
            "token: { secret: true }", "qalipsis.secrets.token" to "abcdef", overrides = mapOf("token" to "clear")
        )

        assertThat(assertThrows<DescriptorException> { configuration.verify() }.message)
            .isEqualTo("test.yaml:1:1: The secret 'token' cannot be set in the configuration of a campaign")
    }

    @Test
    internal fun `should refuse a declared secret as a property`() {
        val configuration = configuration("token: { secret: true }", "token" to "abcdef")

        assertThat(assertThrows<IllegalArgumentException> { configuration.property("token") }.message)
            .isEqualTo("The property 'token' is declared as a secret, use: secret(\"token\")")
    }

    @Test
    internal fun `should read the secrets from the configuration then from the files`() {
        File(directory, "db.password").writeText("from-file\n")
        File(directory, "api-token").writeText("token-from-file")
        File(directory.parentFile, "outside").writeText("outside")
        val configuration = configuration(
            "{}", "qalipsis.secrets.api-token" to "from-properties",
            "scenarios.secrets.directories" to "/does/not/exist,${directory.absolutePath}"
        )

        assertThat(configuration.secret("api-token")).isEqualTo(Secret("from-properties"))
        assertThat(configuration.secret("db.password")).isEqualTo(Secret("from-file"))
        assertThat(configuration.secret("db.password").toString()).isEqualTo("******")
        assertThat(configuration.secret("missing")).isNull()
        assertThrows<IllegalArgumentException> { configuration.secret("../outside") }
        // The secrets are masked as soon as they are read.
        assertThat(SecretRedactor.redact("from-file, from-properties")).isEqualTo("******, ******")
    }

    @Test
    internal fun `should only read the properties, secrets and environment variables visible to the injector`() {
        context = ApplicationContext.run(
            mapOf(
                "target.url" to "http://factory", "qalipsis.secrets.api-token" to "factory-token",
                "property-tenant-1.target.url" to "http://tenant", "property-tenant-1.qalipsis.secrets.api-token" to "tenant-token"
            )
        )
        // Same restriction as the injector of the factories of the commercial edition: the properties of the tenant only.
        val injector = mockk<Injector> {
            every { getProperty(any<String>(), String::class.java) } answers {
                context.getProperty("property-tenant-1.${firstArg<String>()}", String::class.java)
            }
            every { getEnvironmentVariable("TARGET_URL") } returns "http://tenant-environment"
            every { getEnvironmentVariable("PATH") } returns null
        }
        val configuration = DeclaredScenarioConfiguration(injector, listOf(PropertySecretResolver(injector)), emptyMap())

        assertThat(configuration.property("target.url")).isEqualTo("http://tenant")
        assertThat(configuration.secret("api-token")).isEqualTo(Secret("tenant-token"))
        assertThat(configuration.property("datasource.password")).isNull()
        assertThat(configuration.environmentVariable("TARGET_URL")).isEqualTo("http://tenant-environment")
        assertThat(configuration.environmentVariable("PATH")).isNull()
    }

    /**
     * Creates the configuration from its declaration in YAML and the properties set in the environment.
     */
    private fun configuration(
        source: String,
        vararg properties: Pair<String, Any>,
        overrides: Map<String, String> = emptyMap()
    ): DeclaredScenarioConfiguration {
        context = ApplicationContext.run(mapOf(*properties))
        val declarations = DescriptorParser.parse("test.yaml", source.trimIndent()).single().asObject()
        return DeclaredScenarioConfiguration(
            context.getBean(Injector::class.java), context.getBeansOfType(SecretResolver::class.java),
            ConfigurationDeclaration.parse(declarations), overrides
        )
    }
}
