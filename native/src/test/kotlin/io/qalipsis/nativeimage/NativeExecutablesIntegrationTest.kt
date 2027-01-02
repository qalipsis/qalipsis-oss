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

package io.qalipsis.nativeimage

import assertk.all
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.startsWith
import io.qalipsis.core.postgres.PostgresRuntimeConfiguration
import io.qalipsis.core.redis.RedisRuntimeConfiguration
import io.qalipsis.runtime.nativeimage.NativeExecutables
import io.qalipsis.runtime.nativeimage.NativeExecutables.Companion.HEAD
import io.qalipsis.runtime.nativeimage.NativeExecutables.Companion.JSON
import io.qalipsis.runtime.nativeimage.NativeExecutables.Companion.STANDALONE
import io.qalipsis.runtime.nativeimage.NativeExecutables.Companion.get
import io.qalipsis.runtime.nativeimage.NativeExecutables.Companion.poll
import io.qalipsis.runtime.nativeimage.NativeExecutables.Companion.post
import io.qalipsis.runtime.nativeimage.exitCode
import io.qalipsis.runtime.nativeimage.json
import io.qalipsis.runtime.nativeimage.runCluster
import io.qalipsis.runtime.nativeimage.runToCompletion
import io.qalipsis.runtime.nativeimage.serve
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.testcontainers.containers.Network
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.MountableFile

/**
 * Runs the native executables of the head and of the standalone runtime in a container, as users do.
 */
@Testcontainers
@Timeout(180)
internal class NativeExecutablesIntegrationTest {

    @Test
    internal fun `should display the version and the help`() {
        assertThat(execute("--version").logs).contains(System.getProperty("qalipsis.expected-version"))
        assertThat(execute("--help").logs).contains("Usage: qalipsis [")
    }

    @Test
    internal fun `should execute the sample scenario and export the reports`() {
        execute(
            "--autostart", "-s", "native-sample",
            *consoleReport, "-c", "report.export.junit.enabled=true", "-c", "report.export.html.enabled=true"
        ).use { process ->
            assertThat(process.exitCode, process.logs).isEqualTo(0)
            assertThat(process.logs).all {
                contains("verify-value")
                contains("SUCCESSFUL")
            }
        }
    }

    @Test
    internal fun `should fail when the sample scenario has failures`() {
        execute("--autostart", "-s", "native-sample-with-failures", *consoleReport).use { process ->
            assertThat(process.exitCode, process.logs).isEqualTo(FAILED_CAMPAIGN_CODE)
        }
    }

    @Test
    internal fun `should execute a declarative scenario`() {
        executable(STANDALONE, "--autostart", "-f", "/app/scenario.yaml", "--scenario-file-only", *consoleReport)
            .withCopyFileToContainer(MountableFile.forClasspathResource("declarative-scenario.yaml"), "/app/scenario.yaml")
            .runToCompletion().use { process ->
                assertThat(process.exitCode, process.logs).isEqualTo(0)
                assertThat(process.logs).contains("declarative-native-sample")
            }
    }

    @Test
    internal fun `should apply the logging configuration of the working directory`() {
        executable(STANDALONE, "--autostart", "-s", "native-sample", "-c", "report.export.console-live.enabled=false")
            .withCopyFileToContainer(MountableFile.forClasspathResource("user-logback.xml"), "/app/logback.xml")
            .runToCompletion().use { process ->
                assertThat(process.logs).contains("[user-pattern]")
            }
    }

    @Test
    internal fun `should serve the API, the web application and the reports of a persistent process`() {
        executable(STANDALONE, "--persistent", "--gui", *postgresConfiguration).serve { baseUrl ->
            verifyHeadApi(baseUrl)
            assertThat(get("$baseUrl/").body()).contains("<html")

            // The HTTP server is ready before the embedded factory registered its scenarios.
            poll("the registration of the scenarios") {
                get("$baseUrl/api/scenarios").json().firstOrNull { it["name"].asString() == "native-sample" }
            }
            val campaignKey = post(
                "$baseUrl/api/campaigns",
                """{"name":"Native campaign","scenarios":{"native-sample":{"minionsCount":50,
                    "executionProfile":{"profile":"REGULAR","periodInMs":100,"minionsCountProLaunch":20}}}}"""
            ).json()["key"].asString()
            awaitCampaign(baseUrl, campaignKey, "SUCCESSFUL")

            val taskReference = post("$baseUrl/api/reports", """{"displayName":"Native report","campaignKeys":["$campaignKey"]}""").json()
                .let { report -> post("$baseUrl/api/reports/${report["reference"].asString()}/render", "").json() }["reference"].asString()
            assertThat(awaitPdf("$baseUrl/api/reports/file/$taskReference")).all {
                startsWith("%PDF")
                // The icons that cannot be drawn are silently ignored.
                contains("/Subtype/Image")
            }
        }
    }

    @Test
    internal fun `should refuse an invalid campaign with the details of the violations`() {
        executable(STANDALONE, "--persistent", "--gui", *postgresConfiguration).serve { baseUrl ->
            val response = post("$baseUrl/api/campaigns", """{"name":"x","scenarios":{}}""")
            assertThat(response.statusCode()).isEqualTo(400)
            assertThat(JSON.readTree(response.body())["errors"].size()).isGreaterThan(1)
        }
    }

    @Test
    internal fun `should run a campaign with a head and a factory connected to Redis`() {
        val redis = arrayOf("-c", "redis.uri=redis://$REDIS_ALIAS:6379")
        runCluster(
            head = executable(
                HEAD, "head", "--autostart", "-e", "single-head", "-c", "campaign.required-factories=1", *redis, *consoleReport
            ),
            factory = executable(STANDALONE, "factory", "-s", "native-sample", *redis)
        ) { head ->
            assertThat(head.exitCode, head.logs).isEqualTo(0)
            assertThat(head.logs).contains("was successfully completed")
        }
    }

    @Test
    internal fun `should start the head alone with its database`() {
        executable(
            HEAD, "head", "--persistent", "--gui", "-c", "redis.uri=redis://$REDIS_ALIAS:6379",
            "-c", "hazelcast.cluster-name=native-test", *postgresConfiguration
        ).serve { baseUrl -> verifyHeadApi(baseUrl) }
    }

    private fun verifyHeadApi(baseUrl: String) {
        val name = "Series ${System.nanoTime()}"
        val dataSeries = post("$baseUrl/api/data-series", """{"displayName":"$name","dataType":"METERS","valueName":"executed-steps"}""").json()
        assertThat(dataSeries["displayName"].asString()).isEqualTo(name)
        listOf("data-series?sort=displayName", "campaigns?sort=end:desc", "reports", "scenarios", "zones").forEach { path ->
            assertThat(get("$baseUrl/api/$path").statusCode(), path).isEqualTo(200)
        }
    }

    private fun awaitCampaign(baseUrl: String, key: String, expectedStatus: String) {
        poll("the end of the campaign $key") {
            get("$baseUrl/api/campaigns").json()["elements"].firstOrNull { it["key"].asString() == key }
                ?.takeIf { it["status"].asString() == expectedStatus }
        }
    }

    private fun awaitPdf(url: String): String =
        poll("the PDF report") { get(url).takeIf { it.statusCode() == 200 } }.body()

    private fun execute(vararg arguments: String) = executable(STANDALONE, *arguments).runToCompletion()

    private fun executable(name: String, vararg arguments: String) = EXECUTABLES.container(name, *arguments)

    private companion object {

        const val FAILED_CAMPAIGN_CODE = 201

        const val POSTGRES_ALIAS = "postgres"

        const val REDIS_ALIAS = "redis"

        val NETWORK: Network = Network.newNetwork()

        val EXECUTABLES = NativeExecutables(System.getProperty("qalipsis.native-image"), NETWORK)

        val consoleReport = arrayOf("-c", "report.export.console-live.enabled=false", "-c", "report.export.console.enabled=true")

        val postgresConfiguration = arrayOf(
            "-c", "datasource.host=$POSTGRES_ALIAS",
            "-c", "datasource.username=qalipsis_user",
            "-c", "datasource.password=qalipsis-pwd"
        )

        @JvmStatic
        @Container
        val POSTGRES = PostgresRuntimeConfiguration.createContainer().apply {
            withNetwork(NETWORK)
            withNetworkAliases(POSTGRES_ALIAS)
        }

        @JvmStatic
        @Container
        val REDIS = RedisRuntimeConfiguration.createContainer().apply {
            withNetwork(NETWORK)
            withNetworkAliases(REDIS_ALIAS)
        }
    }
}
