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

package io.qalipsis.core.head.report

import io.aerisconsulting.catadioptre.coInvokeInvisible
import io.mockk.coJustRun
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.qalipsis.core.head.jdbc.repository.ReportFileRepository
import io.qalipsis.core.head.jdbc.repository.ReportTaskRepository
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.qalipsis.test.mockk.WithMockk
import io.qalipsis.test.mockk.coVerifyOnce
import kotlinx.coroutines.CoroutineScope
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit


@WithMockk
internal class ReportsPurgeManagerTest {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    @MockK
    private lateinit var reportTaskRepository: ReportTaskRepository

    @MockK
    private lateinit var reportFileRepository: ReportFileRepository

    private lateinit var reportRecordsTTLConfiguration: ReportRecordsTTLConfiguration

    @AfterEach
    fun tearDown() {
        unmockkStatic(Instant::class)
    }

    @BeforeEach
    fun setUp() {
        reportRecordsTTLConfiguration = mockk {
            every { taskTimeToLive } returns Duration.ofHours(2)
            every { fileTimeToLive } returns Duration.ofHours(5)
        }
    }

    @Test
    fun `uses specified task records time to live to prune report tasks `() = testDispatcherProvider.run {
        //given
        val reportsPurgeManager = buildReportsPurgeManager()
        val currentTime = getTimeMock()
        coJustRun { reportTaskRepository.deleteAllByUpdateTimestampLessThan(any()) }

        //when
        reportsPurgeManager.coInvokeInvisible<Unit>("pruneReportTaskRecords")

        //then
        coVerifyOnce {
            reportTaskRepository.deleteAllByUpdateTimestampLessThan(currentTime.minus(2, ChronoUnit.HOURS))
        }
        confirmVerified(reportTaskRepository)
    }

    @Test
    fun `uses specified file records time to live to prune report files `() = testDispatcherProvider.run {
        //given
        val reportsPurgeManager = buildReportsPurgeManager()
        val currentTime = getTimeMock()
        coJustRun { reportFileRepository.deleteAllByCreationTimestampLessThan(any()) }

        //when
        reportsPurgeManager.coInvokeInvisible<Unit>("pruneReportFileRecords")

        //then
        coVerifyOnce {
            reportFileRepository.deleteAllByCreationTimestampLessThan(currentTime.minus(5, ChronoUnit.HOURS))
        }
        confirmVerified(reportFileRepository)
    }

    private fun getTimeMock(): Instant {
        val now = Instant.now()
        mockkStatic(Instant::class)
        every { Instant.now() } returns now
        return now
    }

    private fun CoroutineScope.buildReportsPurgeManager() = ReportsPurgeManager(
        reportRecordsTTLConfiguration,
        reportTaskRepository,
        reportFileRepository,
        this
    )

}