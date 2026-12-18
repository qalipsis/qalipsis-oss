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


package io.qalipsis.api.annotations

/**
 * Declares a configuration parameter of a scenario, in [Scenario.parameters], so that it can be displayed and set
 * when a campaign is configured. The value is read in the scenario with [Property].
 *
 * <code>
 * @Scenario("my-scenario", parameters = [
 *     ScenarioParameter("target.url", description = "URL of the tested system"),
 *     ScenarioParameter("load.minions", type = ScenarioParameterType.INTEGER, defaultValue = "100")
 * ])
 * fun createMyScenario(@Property("target.url") url: String, @Property("load.minions", "100") minions: Int) {
 *     // ...
 * }
 * </code>
 */
@Target()
@Retention(AnnotationRetention.SOURCE)
annotation class ScenarioParameter(

    /**
     * Key of the parameter in the configuration, such as `target.url`.
     */
    val key: String,

    /**
     * Type of the value.
     */
    val type: ScenarioParameterType = ScenarioParameterType.STRING,

    /**
     * Default value, used when the campaign provides none. A parameter without default value is required.
     */
    val defaultValue: String = "",

    /**
     * Purpose of the parameter.
     */
    val description: String = ""
)

/**
 * Types of the values of the parameters of a scenario.
 *
 * @property key name of the type, as used in the YAML or JSON scenarios
 */
enum class ScenarioParameterType(val key: String) {
    STRING("string"),
    INTEGER("integer"),
    DECIMAL("decimal"),
    BOOLEAN("boolean"),
    DURATION("duration")
}
