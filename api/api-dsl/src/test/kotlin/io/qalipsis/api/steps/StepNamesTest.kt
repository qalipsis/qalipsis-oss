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

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

internal class StepNamesTest {

    @ParameterizedTest
    @ValueSource(strings = ["", "__", "my-step", "My Step 2", "my_step:sub-step", "poll.out.output", "_pipe-8e9b0b7887c6"])
    fun `given a name with allowed characters only when validating then it is valid`(name: String) {
        assertThat(StepNames.isValid(name)).isTrue()
    }

    @ParameterizedTest
    @ValueSource(strings = ["my \"step\"", "my 'step'", "my\\step", "my/step", "my-stép", "my\tstep", "my-step!"])
    fun `given a name with a character not allowed when validating then it is not valid`(name: String) {
        assertThat(StepNames.isValid(name)).isFalse()
    }

    @Test
    fun `given a blank or hidden name when checking the generation then it is required only for them`() {
        assertThat(StepNames.requiresGeneration("")).isTrue()
        assertThat(StepNames.requiresGeneration("  ")).isTrue()
        assertThat(StepNames.requiresGeneration("__")).isTrue()
        assertThat(StepNames.requiresGeneration("_")).isFalse()
        assertThat(StepNames.requiresGeneration("my-step")).isFalse()
    }

    @Test
    fun `given the same parts when generating names then they are the same and keep the hidden aspect`() {
        assertThat(StepNames.generate("", "pipe", "my-scenario", ".0")).isEqualTo("_pipe-${StepNames.hash("my-scenario", ".0")}")
        assertThat(StepNames.generate("__", "pipe", "my-scenario", ".0")).isEqualTo("__pipe-${StepNames.hash("my-scenario", ".0")}")
        assertThat(StepNames.technical("dead-end", "dag-1", "my-step")).isEqualTo("__dead-end-${StepNames.hash("dag-1", "my-step")}")
    }

    @Test
    fun `given parts when hashing then the hash only depends on the parts`() {
        // The value does not depend on the JVM: it is the beginning of the SHA-256 of the parts separated by \u0000.
        assertThat(StepNames.hash("my-scenario", ".0", "pipe")).isEqualTo("8e9b0b7887c6")
        assertThat(StepNames.hash("my-scenario", ".1", "pipe")).isNotEqualTo(StepNames.hash("my-scenario", ".0", "pipe"))
        assertThat(StepNames.hash("ab", "c")).isNotEqualTo(StepNames.hash("a", "bc"))
    }
}
