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

package io.qalipsis.core.configuration


/**
 * Set of environments available to configure QALIPSIS at startup.
 *
 * @author Eric Jessé
 */
object ExecutionEnvironments {
    /**
     * Enables for in-memory repositories instead of persistent ones.
     */
    const val TRANSIENT = "transient"

    /**
     * Automatically starts a campaign when the instance is ready. Is only applicable in
     * conjunction with [STANDALONE].
     */
    const val AUTOSTART = "autostart"

    /**
     * Automatically starts the GUI accessible via the HTTP server.
     */
    const val GUI = "gui"

    /**
     * Only loads and converts the scenarios to report their errors, without running any campaign.
     * Is only applicable in conjunction with [STANDALONE].
     */
    const val VALIDATE = "validate"

    /**
     * Starts an instance with head and factory running aside in the same JVM.
     */
    const val STANDALONE = "standalone"

    /**
     * Enables a factory when it is unique in the cluster.
     */
    const val SINGLE_FACTORY = "single-factory"

    /**
     * Enables a head when it is unique in the cluster.
     */
    const val SINGLE_HEAD = "single-head"

    /**
     * Enables the integration with Redis to support data caching and messaging.
     */
    const val REDIS = "redis"

    /**
     * Enables the integration with PostgreSQL to support data persistence.
     */
    const val POSTGRESQL = "pgsql"

    /**
     * Enables the default configuration for a head.
     */
    const val HEAD = "head"

    /**
     * Enables the default configuration for a factory.
     */
    const val FACTORY = "factory"

}
