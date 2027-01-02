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

package io.qalipsis.runtime.nativeimage

import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Introspected
import io.micronaut.core.beans.BeanIntrospector
import tools.jackson.databind.json.JsonMapper

/**
 * Reads the metadata of the native executables provided by the modules of an edition.
 */
object NativeMetadata {

    /**
     * Returns the names of the introspected classes of the packages.
     */
    fun introspectedTypes(vararg packages: String): List<String> =
        BeanIntrospector.SHARED.findIntrospections(Introspected::class.java, *packages)
            .filterNot { it.hasStereotype(ConfigurationProperties::class.java) }
            .map { it.beanType.name }

    /**
     * Returns the types registered for the reflection with their constructors by the modules `<group>/<artifact>`.
     */
    fun registeredTypes(vararg modules: String): Set<String> = modules.flatMap(::registeredTypes).toSet()

    private fun registeredTypes(module: String): List<String> {
        val path = "META-INF/native-image/$module/reachability-metadata.json"
        return requireNotNull(javaClass.classLoader.getResourceAsStream(path)) { "$path is missing" }.use { metadata ->
            JsonMapper.builder().build().readTree(metadata)["reflection"]
                .filter { it["allDeclaredConstructors"]?.asBoolean() == true }
                .map { it["type"].asString() }
        }
    }
}
