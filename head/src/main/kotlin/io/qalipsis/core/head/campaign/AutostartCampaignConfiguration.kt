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

package io.qalipsis.core.head.campaign

import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.context.annotation.Requires
import io.micronaut.core.bind.annotation.Bindable
import io.micronaut.core.convert.format.MapFormat
import io.micronaut.core.naming.conventions.StringConvention
import io.qalipsis.api.constraints.PositiveDuration
import io.qalipsis.api.context.CampaignKey
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.core.configuration.ExecutionEnvironments
import java.time.Duration
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.PositiveOrZero

/**
 * Configuration of a campaign to start. When the environment [ExecutionEnvironments.AUTOSTART] is active,
 * a bean of that type is created.
 *
 * @property name technical identifier of the campaign
 * @property requiredFactories number of fact
 * @property triggerOffset time to wait before the campaign is triggered, to let the factories process the handshake response
 * @property minionsCountPerScenario when set to a non-null value, specifies the number of minions to create for each scenario
 * @property minionsFactor when minionsCountPerCampaign is not set, the factor applies to the default minions count of each scenario
 * @property speedFactor speed factor for the execution profile
 * @property startOffset offset (in milliseconds) to apply to the ramp-up directive to be sure all the directives for all the scenarios are received when it really comes to start
 * @property configuration values of the configuration properties of the scenarios for the campaign, by key
 * `<scenario>.<property>`, for example `campaign.configuration.my-scenario.http.url=http://localhost`
 *
 * @author Eric Jessé
 */
@Requires(env = [ExecutionEnvironments.AUTOSTART])
@ConfigurationProperties("campaign")
class AutostartCampaignConfiguration {

    @get:NotBlank
    lateinit var name: String

    @get:Positive
    var requiredFactories: Int = 1

    @get:PositiveDuration
    @get:Bindable(defaultValue = "PT500MS")
    var triggerOffset: Duration = Duration.ofMillis(500)

    @get:PositiveOrZero
    var minionsCountPerScenario: Int = 1

    @get:Positive
    var minionsFactor: Double = 1.0

    @get:Positive
    var speedFactor: Double = 1.0

    @get:PositiveDuration
    @get:Bindable(defaultValue = "1s")
    var startOffset: Duration = Duration.ofMillis(1_000)

    // Flat and raw keys: the names of the properties contain dots and are case-sensitive.
    @setparam:MapFormat(transformation = MapFormat.MapTransformation.FLAT, keyFormat = StringConvention.RAW)
    var configuration: Map<String, String> = emptyMap()

    /**
     * Returns the values of the configuration properties that the campaign sets for the scenario [scenarioName].
     */
    fun configurationOf(scenarioName: ScenarioName): Map<String, String> {
        val prefix = "$scenarioName."
        return configuration.filterKeys { it.startsWith(prefix) }.mapKeys { (key, _) -> key.removePrefix(prefix) }
    }

    /**
     * Key of the started campaign, null as long as no campaign could be started.
     */
    var generatedKey: CampaignKey? = null
}