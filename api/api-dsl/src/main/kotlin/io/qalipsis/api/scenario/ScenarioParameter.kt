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

/**
 * Configuration parameter declared by a scenario, which can be set when the scenario is started.
 *
 * @property key key of the parameter, such as `target.url`
 * @property type type of the value, such as `string`, `integer`, `decimal`, `boolean` or `duration`
 * @property required whether a value has to be provided, because the scenario declares no default one
 * @property defaultValue default value as declared by the scenario, if any
 * @property description purpose of the parameter, if any
 * @property secret whether the value is a secret, never declared nor displayed in clear
 */
data class ScenarioParameter(
    val key: String,
    val type: String,
    val required: Boolean,
    val defaultValue: String? = null,
    val description: String? = null,
    val secret: Boolean = false
)
