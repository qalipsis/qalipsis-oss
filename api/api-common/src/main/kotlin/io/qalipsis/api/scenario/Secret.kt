/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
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
 * Sensitive value, such as a password or a token. Its text representation is always masked, so that it cannot be
 * written by mistake: the value has to be read explicitly from [value].
 */
class Secret(val value: String) {

    override fun toString() = MASK

    override fun equals(other: Any?) = other is Secret && value == other.value

    override fun hashCode() = value.hashCode()

    companion object {

        /**
         * Text displayed instead of the sensitive values.
         */
        const val MASK = "******"
    }
}
