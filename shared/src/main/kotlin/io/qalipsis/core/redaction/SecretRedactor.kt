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

package io.qalipsis.core.redaction

import java.util.Collections
import java.util.IdentityHashMap

/**
 * Masks the values of the known secrets in the texts leaving QALIPSIS: logs, events and reports.
 *
 * This is the last line of defense, when a secret is part of a data that has to be displayed, for example in the
 * message of an exception thrown by a driver. It is global to the process, since the logs are.
 *
 * The secrets shorter than [MINIMAL_LENGTH] are not masked: they would match too many unrelated texts.
 */
object SecretRedactor {

    const val MASK = "******"

    const val MINIMAL_LENGTH = 4

    // The longest first, because a secret can be a part of another one.
    @Volatile
    private var secrets = emptyList<String>()

    /**
     * Whether there is at least one secret to mask.
     */
    val isActive: Boolean get() = secrets.isNotEmpty()

    /**
     * Adds a value to mask.
     */
    @Synchronized
    fun register(secret: String) {
        if (secret.length >= MINIMAL_LENGTH && secret.isNotBlank() && secret !in secrets) {
            secrets = (secrets + secret).sortedByDescending { it.length }
        }
    }

    /**
     * Forgets all the secrets, for the tests.
     */
    @Synchronized
    fun clear() {
        secrets = emptyList()
    }

    /**
     * Returns the text with the secrets masked, or the same instance when there is nothing to mask.
     */
    fun redact(text: String): String {
        return secrets.fold(text) { result, secret ->
            if (secret in result) result.replace(secret, MASK) else result
        }
    }

    /**
     * Masks the secrets in the texts, exceptions, collections, arrays and maps. The other values are returned as they are,
     * as well as the ones without any secret.
     */
    fun redactValue(value: Any?): Any? {
        return if (isActive) {
            redactAny(value)
        } else {
            value
        }
    }

    /**
     * Returns the same exception when no message contains a secret, else a copy of the whole chain of causes
     * with the messages masked and the same stack traces.
     */
    fun redact(throwable: Throwable): Throwable {
        return if (isActive && containsSecret(throwable)) {
            copy(throwable, identitySet())
        } else {
            throwable
        }
    }

    /**
     * Masks the secrets in a value and, recursively, in the items of the collections and arrays and in the values of
     * the maps. The keys of the maps are not masked.
     *
     * The original instance is returned when nothing was masked, so that the type of the value only changes when required:
     * a collection or an array containing a secret becomes a [List].
     */
    private fun redactAny(value: Any?): Any? {
        return when (value) {
            is CharSequence -> value.toString().let { text -> redact(text).takeIf { it != text } ?: value }
            is Throwable -> redact(value)
            is Map<*, *> -> value.mapValues { (_, item) -> redactAny(item) }.takeIf { it != value } ?: value
            is Collection<*> -> value.map(::redactAny).takeIf { it != value.toList() } ?: value
            is Array<*> -> value.map(::redactAny).takeIf { it != value.asList() } ?: value
            else -> value
        }
    }

    /**
     * Verifies whether a secret is in the message of the exception, or of any of its causes and suppressed exceptions.
     *
     * This avoids copying the exceptions without secret, which are by far the most frequent.
     */
    private fun containsSecret(throwable: Throwable): Boolean {
        val visited = identitySet()

        // The causes and the suppressed exceptions may be circular: each exception is visited only once.
        fun visit(current: Throwable?): Boolean = current != null && visited.add(current) &&
                (current.toString().let { redact(it) != it } || visit(current.cause) || current.suppressed.any(::visit))
        return visit(throwable)
    }

    /**
     * Copies the exception, its causes and its suppressed exceptions into [RedactedException]s: the message of an
     * exception cannot be changed, and its class cannot be instantiated again in a generic way.
     *
     * The whole tree is copied, even the exceptions without secret, because a cause cannot be replaced either.
     *
     * @param visited exceptions already copied, which are skipped when they are met again in a circular chain
     */
    private fun copy(throwable: Throwable, visited: MutableSet<Throwable>): Throwable {
        visited += throwable
        val cause = throwable.cause?.takeIf { it !in visited }?.let { copy(it, visited) }
        return RedactedException(redact(throwable.toString()), cause).also { result ->
            result.stackTrace = throwable.stackTrace
            throwable.suppressed.filter { it !in visited }.forEach { result.addSuppressed(copy(it, visited)) }
        }
    }

    /**
     * Creates a set comparing the exceptions by instance, since an exception class may override `equals`.
     */
    private fun identitySet(): MutableSet<Throwable> = Collections.newSetFromMap(IdentityHashMap())
}

/**
 * Copy of an exception whose message contained a secret. The message starts with the class of the original exception.
 */
class RedactedException internal constructor(message: String, cause: Throwable?) : RuntimeException(message, cause)
