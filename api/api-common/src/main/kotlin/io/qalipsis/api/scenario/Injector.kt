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

import io.micronaut.context.Qualifier
import io.micronaut.core.annotation.NonNull
import io.micronaut.core.annotation.Nullable
import io.micronaut.core.convert.ConversionService
import java.util.Optional

/**
 *  An interface that provides facilities to inject beans and properties.
 *
 *  @author Svetlana Paliashchuk
 */
interface Injector {

    /**
     * Provides an access to the Micronaut ConversionService
     */
    val conversionService: ConversionService

    fun <T : Any> getProperty(@NonNull name: String, @NonNull requiredType: Class<T>): Optional<T>

    fun <T : Any> getProperty(@NonNull name: String, @NonNull requiredType: Class<T>, @Nullable defaultValue: T): T

    fun <T : Any> getRequiredProperty(@NonNull name: String, @NonNull requiredType: Class<T>): T

    fun <T : Any> getBean(@NonNull beanType: Class<T>, @Nullable qualifier: Qualifier<T>): T

    fun <T : Any> getBean(@NonNull beanType: Class<T>): T

    fun <T : Any> findBean(@NonNull beanType: Class<T>, @Nullable qualifier: Qualifier<T>): Optional<T>

    fun <T : Any> findBean(@NonNull beanType: Class<T>): Optional<T>

    fun <T : Any> getBeansOfType(@NonNull beanType: Class<T>): Collection<T>

    fun <T : Any> getBeansOfType(@NonNull beanType: Class<T>, @Nullable qualifier: Qualifier<T>): Collection<T>

    /**
     * Provides the value of the configuration property [name] that the running campaign sets for the scenario
     * [scenarioName], converted to [requiredType], or an empty value when the campaign does not set it or when no
     * campaign is running.
     *
     * A scenario written in Kotlin is built once, when the factory starts: the values of the campaigns are read while
     * its steps are executed, by the arguments of type [java.util.function.Supplier] annotated with
     * [io.qalipsis.api.annotations.ScenarioParameter].
     */
    fun <T : Any> getCampaignProperty(
        @NonNull scenarioName: String,
        @NonNull name: String,
        @NonNull requiredType: Class<T>
    ): Optional<T> = Optional.empty()

    /**
     * Provides the value of the environment variable [name] visible to the scenarios, or `null` when it is not set.
     * An implementation can restrict the variables a scenario can read, for example to the ones of its tenant.
     */
    fun getEnvironmentVariable(@NonNull name: String): String?

    /**
     * Provides the secret [name] visible to the scenarios, or `null` when it is unknown. The value is registered to be
     * masked in the logs and the reports. An implementation can restrict the secrets a scenario can read, for example
     * to the ones of its tenant.
     *
     * @param name name of the secret, only made of letters, digits, dots, dashes and underscores
     */
    fun getSecret(@NonNull name: String): Secret?

    /**
     * Provides the secret [name] visible to the scenarios.
     *
     * @throws NoSuchElementException when the secret is unknown
     */
    fun getRequiredSecret(@NonNull name: String): Secret =
        getSecret(name) ?: throw NoSuchElementException("The secret '$name' is not set")

}