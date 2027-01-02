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

package io.qalipsis.core.configuration

import io.micronaut.context.ApplicationContextBuilder
import io.micronaut.context.ApplicationContextConfigurer
import io.micronaut.context.annotation.ContextConfigurer
import io.micronaut.core.io.ResourceLoadStrategy
import io.micronaut.core.io.ResourceLoadStrategyType

/**
 * Reads each configuration file from the first location found in the classpath, ignoring the next ones.
 *
 * Since Micronaut 5, the application fails to start when a configuration file is found several times in the classpath.
 * The modules of QALIPSIS and the test resources overriding them provide files with the same names.
 *
 * @author Eric Jessé
 */
@ContextConfigurer
class FirstMatchConfigurationLoader : ApplicationContextConfigurer {

    override fun configure(builder: ApplicationContextBuilder) {
        builder.configurationLoadingStrategy(
            ResourceLoadStrategy.builder().type(ResourceLoadStrategyType.FIRST_MATCH).warnOnDuplicates(false)
        )
    }
}
