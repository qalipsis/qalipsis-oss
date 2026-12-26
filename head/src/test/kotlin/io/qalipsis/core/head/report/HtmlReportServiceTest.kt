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

package io.qalipsis.core.head.report

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.slot
import io.mockk.verify
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.api.report.TimeSeriesMeter
import io.qalipsis.core.head.model.CampaignExecutionDetails
import io.qalipsis.core.head.model.ScenarioExecutionDetails
import io.qalipsis.core.head.model.Zone
import io.qalipsis.test.mockk.WithMockk
import org.junit.jupiter.api.Test
import org.thymeleaf.TemplateEngine
import org.thymeleaf.context.Context
import java.net.URL
import java.time.Instant
import java.time.ZonedDateTime

@WithMockk
internal class HtmlReportServiceTest {

    @MockK
    private lateinit var templateEngine: TemplateEngine

    @Test
    internal fun `should render using the html-campaign-report template name`() {
        // given
        val capturedContext = slot<Context>()
        every { templateEngine.process(any<String>(), capture(capturedContext)) } returns "<html/>"
        val service = HtmlReportService(templateEngine, "1.0.0")
        val campaigns = listOf(minimalDetails("camp-1"))

        // when
        service.render("My Report", campaigns)

        // then
        verify { templateEngine.process("html-campaign-report", any()) }
        confirmVerified(templateEngine)
    }

    @Test
    internal fun `should set all required context variables`() {
        // given
        val capturedContext = slot<Context>()
        every { templateEngine.process(any<String>(), capture(capturedContext)) } returns "<html/>"
        val service = HtmlReportService(templateEngine, "2.5.1")
        val campaigns = listOf(minimalDetails("camp-1"), minimalDetails("camp-2"))
        val beforeCall = Instant.now()

        // when
        service.render("My Title", campaigns)
        val afterCall = Instant.now()

        // then
        val ctx = capturedContext.captured
        assertThat(ctx.getVariable("title")).isEqualTo("My Title")
        assertThat(ctx.getVariable("campaigns")).isEqualTo(campaigns)
        assertThat(ctx.getVariable("version")).isEqualTo("2.5.1")
        assertThat(ctx.getVariable("meterRows")).isEqualTo(HtmlReportMeterRows)
        val generatedTime = (ctx.getVariable("generatedTime") as ZonedDateTime).toInstant()
        assertThat(generatedTime).isNotNull()
        // generatedTime should be between beforeCall and afterCall
        assertThat(generatedTime >= beforeCall && generatedTime <= afterCall).isEqualTo(true)
        verify { templateEngine.process(any<String>(), any()) }
        confirmVerified(templateEngine)
    }

    @Test
    internal fun `should return the string produced by the template engine`() {
        // given
        val expectedHtml = "<html><body>Report</body></html>"
        every { templateEngine.process(any<String>(), any()) } returns expectedHtml
        val service = HtmlReportService(templateEngine, "1.0.0")

        // when
        val result = service.render("Title", listOf(minimalDetails("camp-1")))

        // then
        assertThat(result).isEqualTo(expectedHtml)
        verify { templateEngine.process(any<String>(), any()) }
        confirmVerified(templateEngine)
    }

    @Test
    internal fun `should use the version injected at construction time`() {
        // given
        val capturedContext = slot<Context>()
        every { templateEngine.process(any<String>(), capture(capturedContext)) } returns "<html/>"
        val injectedVersion = "0.18.0-SNAPSHOT"
        val service = HtmlReportService(templateEngine, injectedVersion)

        // when
        service.render("Title", emptyList())

        // then
        assertThat(capturedContext.captured.getVariable("version")).isEqualTo(injectedVersion)
        verify { templateEngine.process(any<String>(), any()) }
        confirmVerified(templateEngine)
    }

    @Test
    internal fun `should render actual HTML with expected content at expected locations`() {
        // given — real Thymeleaf engine, no mocks
        val realEngine = TemplateBeanFactory().templateEngine()
        val service = HtmlReportService(realEngine, "1.5.0")
        val campaign = minimalDetails("camp-1") // name="Campaign camp-1", status=SUCCESSFUL

        // when
        val result = service.render("My Report", listOf(campaign))

        // then
        // <title> tag: th:text="${title} + ' — QALIPSIS Campaign Report'"
        assertThat(result).contains("My Report — QALIPSIS Campaign Report")
        // Campaign name in header: th:text="${campaign.name}"
        assertThat(result).contains("Campaign camp-1")
        // Status badge: th:text="${campaign.status?.name() ?: '—'}"
        assertThat(result).contains("SUCCESSFUL")
        // Footer version: th:text="'v' + ${version}"
        assertThat(result).contains("v1.5.0")
        // Footer generated time: 'Generated ' + temporals.format(...) + ' UTC'
        assertThat(result).contains("Generated ")
        assertThat(result).contains(" UTC")
        // Footer title in <code>: th:text="${title}"
        assertThat(result).contains(">My Report<")
    }

    @Test
    internal fun `should render the title of the resolved zones of the distribution of the scenario`() {
        // given — real Thymeleaf engine, no mocks
        val realEngine = TemplateBeanFactory().templateEngine()
        val service = HtmlReportService(realEngine, "1.5.0")
        val campaign = minimalDetails(
            key = "camp-zones",
            scenarios = listOf(scenarioWithZoneDistribution(mapOf("fr" to 60, "unknown-zone" to 40)))
        ).apply {
            resolvedZones = listOf(
                Zone(key = "fr", title = "France", description = "Paris", imagePath = URL("http://localhost/fr.png"))
            )
        }

        // when
        val result = service.render("My Report", listOf(campaign))

        // then the resolved zone is displayed with its title and image, the unresolved one with its key.
        assertThat(result).contains("France")
        assertThat(result).contains("http://localhost/fr.png")
        assertThat(result).contains("unknown-zone")
        assertThat(result).contains("60%")
        assertThat(result).contains("40%")
    }

    @Test
    internal fun `should render the meters grouped by name and ordered by zone`() {
        // given — real Thymeleaf engine, no mocks
        val realEngine = TemplateBeanFactory().templateEngine()
        val service = HtmlReportService(realEngine, "1.5.0")
        val now = Instant.now()
        val campaign = minimalDetails(
            key = "camp-meters",
            meters = listOf(
                TimeSeriesMeter(name = "step-execution", timestamp = now, type = "timer", count = 3000, tags = mapOf("status" to "completed")),
                TimeSeriesMeter(name = "step-execution", timestamp = now, type = "timer", count = 0, tags = mapOf("status" to "failed")),
                TimeSeriesMeter(name = "requests", timestamp = now, type = "counter", count = 5, tags = mapOf("zone" to "eu")),
                TimeSeriesMeter(name = "requests", timestamp = now, type = "counter", count = 5),
            )
        )

        // when
        val result = service.render("My Report", listOf(campaign))

        // then the name is displayed once per name, the tags once per group and the zone on its row.
        assertThat(Regex(">step-execution<").findAll(result).count()).isEqualTo(1)
        assertThat(result).contains(">status=completed<")
        assertThat(result).contains(">status=failed<")
        assertThat(result).contains("mtt-subgroup")
        assertThat(Regex(">requests<").findAll(result).count()).isEqualTo(1)
        assertThat(result).contains(">zone=eu<")
    }

    // ---------------------------------------------------------------------------
    // Helper
    // ---------------------------------------------------------------------------

    private fun minimalDetails(
        key: String,
        scenarios: List<ScenarioExecutionDetails> = emptyList(),
        meters: List<TimeSeriesMeter> = emptyList(),
    ): CampaignExecutionDetails = CampaignExecutionDetails(
        version = Instant.now(),
        key = key,
        creation = Instant.now(),
        name = "Campaign $key",
        speedFactor = 1.0,
        scheduledMinions = null,
        start = null,
        end = null,
        status = ExecutionStatus.SUCCESSFUL,
        zones = emptySet(),
        startedMinions = null,
        completedMinions = null,
        successfulExecutions = null,
        failedExecutions = null,
        scenarios = scenarios,
        meters = meters
    )

    private fun scenarioWithZoneDistribution(zoneDistribution: Map<String, Int>) = ScenarioExecutionDetails(
        id = "scenario-1",
        name = "Scenario 1",
        start = Instant.now(),
        end = Instant.now(),
        startedMinions = 10,
        completedMinions = 10,
        successfulExecutions = 10,
        failedExecutions = 0,
        status = ExecutionStatus.SUCCESSFUL,
        zoneDistribution = zoneDistribution
    )
}
