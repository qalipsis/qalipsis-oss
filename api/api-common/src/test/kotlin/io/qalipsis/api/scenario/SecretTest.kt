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

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test

internal class SecretTest {

    @Test
    internal fun `given a resolved secret when it is read several times then the current value is returned each time`() {
        var current = "first"
        val secret = Secret.resolvedBy { current }

        assertThat(secret.value).isEqualTo("first")
        current = "second"
        assertThat(secret.value).isEqualTo("second")
        assertThat(secret).isEqualTo(Secret("second"))
    }

    @Test
    internal fun `given a secret when it is printed then its value is masked`() {
        assertThat(Secret("t0k3n").toString()).isEqualTo("******")
        assertThat("${Secret.resolvedBy { "t0k3n" }}").isEqualTo("******")
    }
}
