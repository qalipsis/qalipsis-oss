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
package io.qalipsis.api.steps

import io.qalipsis.api.context.StepName
import java.security.MessageDigest

/**
 * Rules and generation of the names of the steps.
 *
 * The generated names are deterministic: the same step of the same scenario gets the same name on all the factories,
 * in all the zones and after a restart, so that its meters and events can be aggregated and compared.
 */
object StepNames {

    /**
     * Prefix of the names generated for the steps the user did not name.
     */
    const val ANONYMOUS_PREFIX = "_"

    /**
     * Prefix of the names of the hidden or technical steps. A step named with this value only gets a generated
     * hidden name.
     */
    const val HIDDEN_PREFIX = "__"

    /**
     * Description of the characters allowed in a step name, for the error messages.
     */
    const val ALLOWED_CHARACTERS = "ASCII letters and digits, spaces, dashes (-), underscores (_), colons (:) and dots (.)"

    private val VALID_NAME = Regex("[A-Za-z0-9 _:.-]*")

    private const val HASH_ALGORITHM = "SHA-256"

    /**
     * Number of hexadecimal characters of the hash kept in a generated name.
     */
    private const val HASH_LENGTH = 12

    private const val PARTS_SEPARATOR = '\u0000'

    /**
     * Verifies that [name] only contains the [ALLOWED_CHARACTERS].
     */
    fun isValid(name: String): Boolean = VALID_NAME.matches(name)

    /**
     * Verifies whether [name] requires a name to be generated: either it is blank or only requests a hidden step.
     */
    fun requiresGeneration(name: String): Boolean = name.isBlank() || name == HIDDEN_PREFIX

    /**
     * Generates a deterministic name for a step named [name] by the user (blank or [HIDDEN_PREFIX]), keeping the
     * hidden aspect.
     *
     * @param role short description of the step, such as its type
     * @param parts values identifying the step in its scenario, which do not depend on the JVM
     */
    fun generate(name: String, role: String, vararg parts: Any?): StepName {
        val prefix = if (name == HIDDEN_PREFIX) HIDDEN_PREFIX else ANONYMOUS_PREFIX
        return "$prefix$role-${hash(*parts)}"
    }

    /**
     * Generates a deterministic name for a technical step, hidden from the users.
     *
     * @param role short description of the step
     * @param parts values identifying the step in its scenario, which do not depend on the JVM
     */
    fun technical(role: String, vararg parts: Any?): StepName = "$HIDDEN_PREFIX$role-${hash(*parts)}"

    /**
     * Calculates a short hexadecimal hash of the string representations of [parts].
     */
    fun hash(vararg parts: Any?): String {
        val digest = MessageDigest.getInstance(HASH_ALGORITHM)
            .digest(parts.joinToString(PARTS_SEPARATOR.toString()).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(HASH_LENGTH)
    }
}
