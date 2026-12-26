/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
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

package io.qalipsis.core.head.report.meters

import io.micronaut.context.annotation.Requirements
import io.micronaut.context.annotation.Requires
import io.qalipsis.api.config.MetersConfig.EXPORT_CONFIGURATION
import io.qalipsis.core.configuration.ExecutionEnvironments.TRANSIENT
import jakarta.inject.Singleton
import org.h2.jdbcx.JdbcDataSource
import javax.sql.DataSource

/**
 * URL of the in-memory H2 database storing the campaign meters.
 *
 * The database is not closed by the H2 shutdown hook (DB_CLOSE_ON_EXIT=FALSE), otherwise its content would be
 * dropped as soon as the process is interrupted, before the reports of the aborted campaign are published.
 */
internal const val H2_CAMPAIGN_METERS_JDBC_URL =
    "jdbc:h2:mem:qalipsis_campaign_meters;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;MODE=PostgreSQL"

@Singleton
@Requirements(
    Requires(env = [TRANSIENT]),
    Requires(property = "${EXPORT_CONFIGURATION}.default.enabled", notEquals = "false")
)
internal class H2CampaignMeterFeedbackListener(
    campaignOwnershipChecker: CampaignOwnershipChecker
) : AbstractCampaignMeterFeedbackListener(campaignOwnershipChecker) {

    override val dataSource: DataSource = JdbcDataSource().also {
        it.setURL(H2_CAMPAIGN_METERS_JDBC_URL)
        it.connection.use { conn ->
            conn.createStatement().use { stmt -> stmt.execute(CREATE_TABLE_SQL) }
        }
    }

    private companion object {
        const val CREATE_TABLE_SQL = """CREATE TABLE IF NOT EXISTS campaign_meters (
            name VARCHAR(255) NOT NULL,
            tags VARCHAR(4096),
            timestamp TIMESTAMP NOT NULL,
            tenant VARCHAR(255),
            campaign VARCHAR(255),
            scenario VARCHAR(255),
            "type" VARCHAR(50) NOT NULL,
            "count" DOUBLE PRECISION,
            "value" DOUBLE PRECISION,
            "sum" DOUBLE PRECISION,
            mean DOUBLE PRECISION,
            unit VARCHAR(50),
            "max" DOUBLE PRECISION,
            other VARCHAR(4096)
        )"""
    }
}
