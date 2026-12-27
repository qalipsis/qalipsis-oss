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
 * Injects a configuration parameter into an argument of a function annotated with [Scenario], or of the constructor of
 * its class, and declares it as a parameter of the scenario, so that it can be displayed and set when a campaign is
 * configured.
 *
 * The type of the parameter is deduced from the one of the argument: `integer` for the integer numbers, `decimal` for
 * the other numbers, `boolean`, `duration` for [java.time.Duration], and `string` otherwise.
 * An argument of type [java.util.Optional] is not required; any other argument without [defaultValue] is required.
 *
 * An argument of type `io.qalipsis.api.scenario.Secret` is a secret: it is never set nor displayed with the campaign,
 * and cannot have a default value. Read its value in the steps, while the campaign runs: the secrets of a tenant are
 * only provided to the factories for its campaigns.
 *
 * <code>
 * @Scenario("my-scenario")
 * fun createMyScenario(
 *     @ScenarioParameter("target.url", description = "URL of the tested system") url: String,
 *     @ScenarioParameter("load.minions", defaultValue = "100") minions: Int,
 *     @ScenarioParameter("shop.api-token") apiToken: Secret
 * ) {
 *     // ...
 *     //   header("Authorization", "Bearer ${apiToken.value}")
 * }
 * </code>
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.SOURCE)
annotation class ScenarioParameter(

    /**
     * Key of the parameter in the configuration, such as `target.url`.
     */
    val key: String,

    /**
     * Default value, used when the campaign provides none.
     */
    val defaultValue: String = "",

    /**
     * Purpose of the parameter.
     */
    val description: String = ""
)
