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

import assertk.all
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isSameInstanceAs
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

internal class SecretRedactorTest {

    @BeforeEach
    internal fun setUp() {
        SecretRedactor.clear()
    }

    @AfterEach
    internal fun tearDown() {
        SecretRedactor.clear()
    }

    @Test
    internal fun `given nested secrets when redacting then the longest one is masked first`() {
        SecretRedactor.register("token")
        SecretRedactor.register("token-12345")

        assertThat(SecretRedactor.redact("a token-12345 and a token")).isEqualTo("a ****** and a ******")
    }

    @Test
    internal fun `given short or blank values when registering then they are ignored`() {
        SecretRedactor.register("abc")
        SecretRedactor.register("      ")

        assertThat(SecretRedactor.isActive).isFalse()
    }

    @Test
    internal fun `given values when redacting then only the ones with a secret are changed`() {
        SecretRedactor.register("s3cr3t")
        val unchanged = listOf("a", 1)

        assertThat(SecretRedactor.redactValue("a s3cr3t")).isEqualTo("a ******")
        assertThat(SecretRedactor.redactValue(mapOf("a" to listOf("s3cr3t", 1)))).isEqualTo(mapOf("a" to listOf("******", 1)))
        assertThat(SecretRedactor.redactValue(arrayOf<Any>("s3cr3t", 1))).isEqualTo(listOf("******", 1))
        assertThat(SecretRedactor.redactValue(unchanged)).isNotNull().isSameInstanceAs(unchanged)
        assertThat(SecretRedactor.redactValue(12)).isEqualTo(12)
        assertThat(SecretRedactor.redactValue(null)).isEqualTo(null)
    }

    @Test
    internal fun `given an exception with a secret in its causes when redacting then the messages are masked`() {
        SecretRedactor.register("s3cr3t")
        val cause = IllegalStateException("Wrong password s3cr3t")
        val exception = RuntimeException("Failure", cause)
        cause.addSuppressed(exception)

        assertThat(SecretRedactor.redact(exception)).all {
            transform { it.message }.isEqualTo("java.lang.RuntimeException: Failure")
            transform { it.stackTrace.toList() }.isEqualTo(exception.stackTrace.toList())
            transform { it.cause?.message }.isEqualTo("java.lang.IllegalStateException: Wrong password ******")
        }
    }

    @Test
    internal fun `given an exception without secret when redacting then it is returned as it is`() {
        SecretRedactor.register("s3cr3t")
        val exception = RuntimeException("Failure")

        assertThat(SecretRedactor.redact(exception)).isSameInstanceAs(exception)
    }
}
