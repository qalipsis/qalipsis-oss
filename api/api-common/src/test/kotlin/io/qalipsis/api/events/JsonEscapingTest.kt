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

package io.qalipsis.api.events

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isSameInstanceAs
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.qalipsis.test.mockk.verifyNever
import org.apache.commons.text.StringEscapeUtils
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

internal class JsonEscapingTest {

    @ParameterizedTest
    @ValueSource(
        strings = [
            "with \"quotes\"", "with \\ backslash", "with / slash", "with\ttab", "with\nnew line", "with\u0001control",
            "with\u007fdelete", "with unicode éàü", "with emoji \uD83D\uDE00", "\"", ""
        ]
    )
    fun `given a string to escape when escaping then the result is the one of StringEscapeUtils`(value: String) {
        assertThat(value.escapeJson()).isEqualTo(StringEscapeUtils.escapeJson(value))
    }

    @Test
    fun `given a string without any character to escape when escaping then it is returned as is without StringEscapeUtils`() {
        mockkStatic(StringEscapeUtils::class)
        try {
            val value = "my-event.name: with spaces_and 123 ~!@#$%^&*()[]{}<>?,.;'`|=+-"

            assertThat(value.escapeJson()).isSameInstanceAs(value)

            verifyNever { StringEscapeUtils.escapeJson(any()) }
        } finally {
            unmockkStatic(StringEscapeUtils::class)
        }
    }
}
