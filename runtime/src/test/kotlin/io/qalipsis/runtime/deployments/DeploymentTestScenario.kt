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
import assertk.assertions.hasValue
import assertk.assertions.isEqualTo
import io.qalipsis.api.annotations.Scenario
import io.qalipsis.api.annotations.ScenarioParameter
import io.qalipsis.api.executionprofile.CompletionMode.GRACEFUL
import io.qalipsis.api.executionprofile.stages
import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.scenario.scenario
import io.qalipsis.api.steps.blackHole
import io.qalipsis.api.steps.delay
import io.qalipsis.api.steps.execute
import io.qalipsis.api.steps.filterNotNull
import io.qalipsis.api.steps.flatten
import io.qalipsis.api.steps.innerJoin
import io.qalipsis.api.steps.pipe
import io.qalipsis.api.steps.returns
import io.qalipsis.api.steps.verify
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Supplier

object DeploymentTestScenario {

    /**
     * Records received at the end of the branch created off load by the split.
     */
    val recordsInSplitBranchOffLoad = AtomicInteger()

    /**
     * Records received at the end of the chain off load, after the split.
     */
    val recordsAfterSplitOffLoad = AtomicInteger()

    @Scenario("deployment-test")
    fun deploymentTest() {
        scenario {
            minionsCount = 500
        }.start()
            .returns(Unit)
            .delay(200)
            .blackHole()
    }

    /**
     * Verifies that the steps read the values that the campaign sets for its parameters and for free entries, while
     * the scenario was built when the factory started.
     */
    @Scenario("deployment-test-with-campaign-configuration")
    fun deploymentTestWithCampaignConfiguration(
        @ScenarioParameter("expected.text", defaultValue = "from-the-factory") text: Supplier<String>,
        @ScenarioParameter("expected.count", defaultValue = "1") count: Supplier<Int>,
        @ScenarioParameter("expected.unset", defaultValue = "default") unset: Supplier<String>,
        injector: Injector
    ) {
        scenario {
            minionsCount = 10
        }.start()
            .returns(Unit)
            .verify {
                assertThat(text.get()).isEqualTo("from-the-campaign")
                assertThat(count.get()).isEqualTo(42)
                assertThat(unset.get()).isEqualTo("default")
                assertThat(
                    injector.getCampaignProperty("deployment-test-with-campaign-configuration", "free.entry", String::class.java)
                ).hasValue("free value")
            }
    }

    @Scenario("deployment-test-with-failures")
    fun deploymentTestWithFailures() {
        scenario {
            minionsCount = 500
        }.start()
            .returns(Unit)
            .delay(200)
            .execute<Unit, Unit> {
                throw RuntimeException("There is a failure")
            }
            .blackHole()
    }

    @Scenario("deployment-test-with-singleton")
    fun deploymentTestWithSingleton() {
        val minions = 500
        val counter = AtomicInteger(0)
        scenario {
            minionsCount = minions
        }.start()
            .returns { counter.incrementAndGet() }
            .pipe()
            .innerJoin()
            .using { "${it.value}" }
            .on {
                it.returns { (1..minions).toList() }
                    .flatten()
            }
            .having { "${it.value}" }
            .filterNotNull()
            .verify {
                assertThat(it.first).isEqualTo(it.second)
            }
    }

    @Scenario("deployment-test-with-repeated-minions-in-stages")
    fun deploymentTestWithRepeatedMinionsInStages() {
        val minions = 5_000
        scenario {
            minionsCount = minions
            profile {
                stages(GRACEFUL) {
                    stage(
                        minionsPercentage = 50.0,
                        rampUpDurationMs = 1000,
                        totalDurationMs = 2000,
                        resolutionMs = 100
                    )
                    stage(
                        minionsPercentage = 20.0,
                        rampUpDurationMs = 500,
                        totalDurationMs = 800,
                        resolutionMs = 50
                    )
                    stage(
                        minionsPercentage = 30.0,
                        rampUpDurationMs = 1000,
                        totalDurationMs = 2000,
                        resolutionMs = 100
                    )
                }
            }
        }.start()
            .returns<Unit> { }
            .delay(300)
    }

    /**
     * The split creates a new DAG off load: the minion off load executes both DAGs, with delays to complete the
     * branch and the main chain at different moments.
     */
    @Scenario("deployment-test-with-split-off-load")
    fun deploymentTestWithSplitOffLoad() {
        val scenario = scenario {
            minionsCount = 1
        }
        scenario.start()
            .returns(1)
            .delay(2000)

        scenario.returns(5)
            .split {
                delay(200)
                    .verify {
                        assertThat(it).isEqualTo(5)
                        recordsInSplitBranchOffLoad.incrementAndGet()
                    }
            }
            .delay(500)
            .verify {
                assertThat(it).isEqualTo(5)
                recordsAfterSplitOffLoad.incrementAndGet()
            }
    }
}
