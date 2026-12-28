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

package io.qalipsis.runtime.deployments

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.core.redis.RedisRuntimeConfiguration
import io.qalipsis.runtime.Qalipsis
import io.qalipsis.runtime.bootstrap.QalipsisBootstrap
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Test class to validate the execution of QALIPSIS as a standalone application.
 *
 * @author Eric Jessé
 */
@Testcontainers
@Timeout(60)
internal class ClusterDeploymentIntegrationTest : AbstractDeploymentIntegrationTest() {

    @Test
    internal fun `should create a cluster and autostart the campaign, then shutdown the cluster`() {
        // given
        val headConfig = arrayOf(
            "head",
            "--autostart",
            "-e", "single-head",
            "-c", "campaign.required-factories=2",
            "-c", "campaign.start-offset=200ms",
            "-c", "redis.uri=${REDIS_CONTAINER.testProperties()["redis.uri"]}",
            "-c", "report.export.console.enabled=false",
            "-c", "report.export.junit.enabled=false",
            "-c", "report.export.junit.folder=build/test-results/standalone-deployment",
        )
        val factoryConfig = arrayOf(
            "factory",
            "-s", "deployment-test",
            "-c", "redis.uri=${REDIS_CONTAINER.testProperties()["redis.uri"]}",
        )

        log.info { "Starting the head..." }
        val head = CompletableFuture.supplyAsync {
            QalipsisBootstrap().start(headConfig)
        }

        val factory1 = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = factoryConfig,
            workingDirectory = Files.createTempDirectory("factory-1").toFile()
        )

        log.info { "Starting the factory 2..." }
        val factory2 = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = factoryConfig,
            workingDirectory = Files.createTempDirectory("factory-2").toFile()
        )

        // then
        try {
            val headCode = head.get(60, TimeUnit.SECONDS)
            factory1.await(Duration.ofSeconds(2))
            factory2.await(Duration.ofSeconds(2))
            assertThat(headCode).isEqualTo(0)
        } finally {
            log.error { "Factory 1 OUTPUT: ${factory1.outputLines.joinToString(separator = "\n\t")}" }
            log.error { "Factory 2 OUTPUT: ${factory2.outputLines.joinToString(separator = "\n\t")}" }
        }
        assertThat(factory1.process.exitValue()).isEqualTo(0)
        assertThat(factory2.process.exitValue()).isEqualTo(0)
    }

    @Test
    internal fun `should create a cluster and autostart the campaign with values for the scenario, then shutdown the cluster`() {
        // given
        val scenario = "deployment-test-with-campaign-configuration"
        val headConfig = arrayOf(
            "head",
            "--autostart",
            "-e", "single-head",
            "-c", "campaign.required-factories=2",
            "-c", "campaign.start-offset=200ms",
            "-c", "campaign.configuration.$scenario.expected.text=from-the-campaign",
            "-c", "campaign.configuration.$scenario.expected.count=42",
            "-c", "campaign.configuration.$scenario.free.entry=free value",
            "-c", "redis.uri=${REDIS_CONTAINER.testProperties()["redis.uri"]}",
            "-c", "report.export.console.enabled=false",
            "-c", "report.export.junit.enabled=false",
            "-c", "report.export.junit.folder=build/test-results/standalone-deployment",
        )
        // The factories have their own value, that the campaign overrides.
        val factoryConfig = arrayOf(
            "factory",
            "-s", scenario,
            "-c", "expected.text=from-the-factory-configuration",
            "-c", "redis.uri=${REDIS_CONTAINER.testProperties()["redis.uri"]}",
        )

        log.info { "Starting the head..." }
        val head = CompletableFuture.supplyAsync {
            QalipsisBootstrap().start(headConfig)
        }

        val factory1 = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = factoryConfig,
            workingDirectory = Files.createTempDirectory("factory-1").toFile()
        )

        log.info { "Starting the factory 2..." }
        val factory2 = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = factoryConfig,
            workingDirectory = Files.createTempDirectory("factory-2").toFile()
        )

        // then
        try {
            val headCode = head.get(60, TimeUnit.SECONDS)
            factory1.await(Duration.ofSeconds(2))
            factory2.await(Duration.ofSeconds(2))
            assertThat(headCode).isEqualTo(0)
        } finally {
            log.error { "Factory 1 OUTPUT: ${factory1.outputLines.joinToString(separator = "\n\t")}" }
            log.error { "Factory 2 OUTPUT: ${factory2.outputLines.joinToString(separator = "\n\t")}" }
        }
        assertThat(factory1.process.exitValue()).isEqualTo(0)
        assertThat(factory2.process.exitValue()).isEqualTo(0)
    }

    @Test
    internal fun `should create a cluster and autostart the campaign with singletons and joins, then shutdown the cluster`() {
        // given
        val headConfig = arrayOf(
            "head",
            "--autostart",
            "-e", "single-head",
            "-c", "campaign.required-factories=2",
            "-c", "campaign.start-offset=200ms",
            "-c", "redis.uri=${REDIS_CONTAINER.testProperties()["redis.uri"]}",
            "-c", "report.export.console.enabled=false",
            "-c", "report.export.junit.enabled=false",
            "-c", "report.export.junit.folder=build/test-results/standalone-deployment",
            "-c", "logging.level.io.qalipsis.runtime.bootstrap=TRACE",
            "-c", "logging.level.io.qalipsis.core.head.campaign.AbstractCampaignExecutor=TRACE",
        )
        val factoryConfig = arrayOf(
            "factory",
            "-s", "deployment-test-with-singleton",
            "-c", "redis.uri=${REDIS_CONTAINER.testProperties()["redis.uri"]}",
            "-c", "logging.level.io.qalipsis.runtime.bootstrap=TRACE",
            "-c", "logging.level.io.qalipsis.core.factory.orchestration=DEBUG",
        )
        log.info { "Starting the head..." }
        val head = CompletableFuture.supplyAsync {
            QalipsisBootstrap().start(headConfig)
        }

        val factory1 = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = factoryConfig,
            workingDirectory = Files.createTempDirectory("factory-1").toFile()
        )

        log.info { "Starting the factory 2..." }
        val factory2 = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = factoryConfig,
            workingDirectory = Files.createTempDirectory("factory-2").toFile()
        )

        // then
        try {
            val headCode = head.get(60, TimeUnit.SECONDS)
            factory1.await(Duration.ofSeconds(2))
            factory2.await(Duration.ofSeconds(2))
            assertThat(headCode).isEqualTo(0)
        } finally {
            log.error { "Factory 1 OUTPUT: ${factory1.outputLines.joinToString(separator = "\n\t")}" }
            log.error { "Factory 2 OUTPUT: ${factory2.outputLines.joinToString(separator = "\n\t")}" }
        }
        assertThat(factory1.process.exitValue()).isEqualTo(0)
        assertThat(factory2.process.exitValue()).isEqualTo(0)
    }

    @Test
    internal fun `should create a cluster and autostart the campaign with DAGs off load, then shutdown the cluster`() {
        // given
        val headConfig = arrayOf(
            "head",
            "--autostart",
            "-e", "single-head",
            "-c", "campaign.required-factories=2",
            "-c", "campaign.start-offset=200ms",
            "-c", "redis.uri=${REDIS_CONTAINER.testProperties()["redis.uri"]}",
            "-c", "report.export.console.enabled=false",
            "-c", "report.export.junit.enabled=false",
            "-c", "report.export.junit.folder=build/test-results/standalone-deployment",
            "-c", "logging.level.io.qalipsis.runtime.bootstrap=TRACE",
            "-c", "logging.level.io.qalipsis.core.head.campaign.AbstractCampaignExecutor=TRACE",
        )
        val factoryConfig = arrayOf(
            "factory",
            "-s", "deployment-test-with-split-off-load",
            "-c", "redis.uri=${REDIS_CONTAINER.testProperties()["redis.uri"]}",
            "-c", "logging.level.io.qalipsis.runtime.bootstrap=TRACE",
            "-c", "logging.level.io.qalipsis.core.factory.orchestration=DEBUG",
        )
        log.info { "Starting the head..." }
        val head = CompletableFuture.supplyAsync {
            QalipsisBootstrap().start(headConfig)
        }

        val factory1 = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = factoryConfig,
            workingDirectory = Files.createTempDirectory("factory-1").toFile()
        )

        log.info { "Starting the factory 2..." }
        val factory2 = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = factoryConfig,
            workingDirectory = Files.createTempDirectory("factory-2").toFile()
        )

        // then
        try {
            val headCode = head.get(60, TimeUnit.SECONDS)
            factory1.await(Duration.ofSeconds(2))
            factory2.await(Duration.ofSeconds(2))
            assertThat(headCode).isEqualTo(0)
        } finally {
            log.error { "Factory 1 OUTPUT: ${factory1.outputLines.joinToString(separator = "\n\t")}" }
            log.error { "Factory 2 OUTPUT: ${factory2.outputLines.joinToString(separator = "\n\t")}" }
        }
        assertThat(factory1.process.exitValue()).isEqualTo(0)
        assertThat(factory2.process.exitValue()).isEqualTo(0)
    }

    @Test
    internal fun `should create a cluster and autostart the campaign with stages and repeated minions, then shutdown the cluster`() {
        // given
        val headConfig = arrayOf(
            "head",
            "--autostart",
            "-e", "single-head",
            "-c", "campaign.required-factories=2",
            "-c", "campaign.start-offset=200ms",
            "-c", "redis.uri=${REDIS_CONTAINER.testProperties()["redis.uri"]}",
            "-c", "report.export.console.enabled=false",
            "-c", "report.export.junit.enabled=false",
            "-c", "report.export.junit.folder=build/test-results/standalone-deployment",
            "-c", "logging.level.io.qalipsis.runtime.bootstrap=TRACE",
            "-c", "logging.level.io.qalipsis.core.head.campaign.AbstractCampaignExecutor=TRACE",
        )
        val factoryConfig = arrayOf(
            "factory",
            "-s", "deployment-test-with-repeated-minions-in-stages",
            "-c", "redis.uri=${REDIS_CONTAINER.testProperties()["redis.uri"]}",
            "-c", "logging.level.io.qalipsis.runtime.bootstrap=TRACE",
        )
        log.info { "Starting the head..." }
        val head = CompletableFuture.supplyAsync {
            QalipsisBootstrap().start(headConfig)
        }

        val factory1 = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = factoryConfig,
            workingDirectory = Files.createTempDirectory("factory-1").toFile()
        )

        log.info { "Starting the factory 2..." }
        val factory2 = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = factoryConfig,
            workingDirectory = Files.createTempDirectory("factory-2").toFile()
        )

        // then
        try {
            val headCode = head.get(60, TimeUnit.SECONDS)
            factory1.await(Duration.ofSeconds(2))
            factory2.await(Duration.ofSeconds(2))
            assertThat(headCode).isEqualTo(0)
        } finally {
            log.error { "Factory 1 OUTPUT: ${factory1.outputLines.joinToString(separator = "\n\t")}" }
            log.error { "Factory 2 OUTPUT: ${factory2.outputLines.joinToString(separator = "\n\t")}" }
        }
        assertThat(factory1.process.exitValue()).isEqualTo(0)
        assertThat(factory2.process.exitValue()).isEqualTo(0)
    }

    companion object {

        @JvmStatic
        @Container
        val REDIS_CONTAINER = RedisRuntimeConfiguration.createContainer()

        val log = logger()
    }

}