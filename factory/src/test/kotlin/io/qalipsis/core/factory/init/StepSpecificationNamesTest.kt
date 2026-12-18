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

package io.qalipsis.core.factory.init

import assertk.all
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.each
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import assertk.assertions.matchesPredicate
import assertk.assertions.messageContains
import assertk.assertions.prop
import assertk.assertions.startsWith
import io.qalipsis.api.exceptions.InvalidSpecificationException
import io.qalipsis.api.steps.PipeStepSpecification
import io.qalipsis.api.steps.StepNames
import io.qalipsis.api.steps.StepSpecification
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

internal class StepSpecificationNamesTest {

    @ParameterizedTest
    @ValueSource(strings = ["my \"step\"", "my\\step", "my-stép", "my/step"])
    fun `given a step with a name not allowed when resolving then an exception names the step`(name: String) {
        val roots = listOf(pipe("my-root", pipe(name)))

        val exception = assertThrows<InvalidSpecificationException> { StepSpecificationNames.resolve("my-scenario", roots) }

        assertThat(exception).all {
            messageContains("'$name'")
            messageContains("my-scenario")
            messageContains(StepNames.ALLOWED_CHARACTERS)
        }
    }

    @Test
    fun `given steps without names when resolving then the names are generated and the given ones are kept`() {
        val roots = listOf(pipe("my root:1", pipe(""), pipe("__"), pipe("   ")), pipe(""))

        StepSpecificationNames.resolve("my-scenario", roots)

        val names = allNames(roots)
        assertThat(names[0]).isEqualTo("my root:1")
        assertThat(names[1]).startsWith("_pipe-")
        assertThat(names[2]).startsWith("__pipe-")
        assertThat(names[3]).startsWith("_pipe-")
        assertThat(names[4]).startsWith("_pipe-")
        assertThat(names.toSet()).hasSize(names.size)
        assertThat(names).each { it.matchesPredicate(StepNames::isValid) }
    }

    @Test
    fun `given the same scenario loaded twice when resolving then the names are the same`() {
        val names = (1..2).map {
            val roots = listOf(pipe("", pipe(""), pipe("", pipe("__"))), pipe(""))
            StepSpecificationNames.resolve("my-scenario", roots)
            allNames(roots)
        }

        assertThat(names[0]).isEqualTo(names[1])
        assertThat(names[0][0]).isEqualTo(StepNames.generate("", "pipe", "my-scenario", ".0", "pipe", 0))
    }

    @Test
    fun `given the same position in different scenarios when resolving then the names differ`() {
        val roots1 = listOf(pipe(""))
        val roots2 = listOf(pipe(""))

        StepSpecificationNames.resolve("my-scenario", roots1)
        StepSpecificationNames.resolve("my-other-scenario", roots2)

        assertThat(roots1[0].name == roots2[0].name).isEqualTo(false)
    }

    @Test
    fun `given a generated name already used by the user when resolving then another name is generated`() {
        val alreadyUsedName = StepNames.generate("", "pipe", "my-scenario", ".1", "pipe", 0)
        val roots = listOf(pipe(alreadyUsedName), pipe(""))

        StepSpecificationNames.resolve("my-scenario", roots)

        assertThat(roots[1]).prop(StepSpecification<*, *, *>::name).all {
            isNotNull()
            isEqualTo(StepNames.generate("", "pipe", "my-scenario", ".1", "pipe", 1))
        }
    }

    @Test
    fun `given a step reachable twice when resolving then it is only named once`() {
        val shared = pipe("")
        val roots = listOf(pipe("first", shared), pipe("second", shared))

        StepSpecificationNames.resolve("my-scenario", roots)

        assertThat(shared.name).isEqualTo(StepNames.generate("", "pipe", "my-scenario", ".0.0", "pipe", 0))
        assertThat(StepNames.isValid(shared.name)).isTrue()
    }

    private fun pipe(name: String, vararg nextSteps: StepSpecification<*, *, *>) =
        PipeStepSpecification<Any?>().also { spec ->
            spec.name = name
            @Suppress("UNCHECKED_CAST")
            (spec.nextSteps as MutableList<StepSpecification<*, *, *>>).addAll(nextSteps)
        }

    private fun allNames(steps: List<StepSpecification<*, *, *>>): List<String> =
        steps.flatMap { listOf(it.name) + allNames(it.nextSteps) }
}
