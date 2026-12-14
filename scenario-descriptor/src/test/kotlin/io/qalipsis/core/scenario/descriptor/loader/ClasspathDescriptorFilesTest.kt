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

package io.qalipsis.core.scenario.descriptor.loader

import assertk.all
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.endsWith
import assertk.assertions.isEqualTo
import assertk.assertions.prop
import assertk.assertions.startsWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.URLClassLoader
import java.time.Instant
import java.util.jar.JarOutputStream
import java.util.zip.ZipEntry

internal class ClasspathDescriptorFilesTest {

    private val modification = Instant.parse("2026-12-14T10:00:00Z")

    @Test
    internal fun `should find the files of a directory and of a jar`(@TempDir directory: File) {
        // given
        val classes = File(directory, "classes")
        listOf("scenarios/b.yaml", "scenarios/a/c.JSON", "scenarios/d.yml", "scenarios/e.txt", "other/f.yaml").forEach {
            File(classes, it).apply { parentFile.mkdirs() }.apply { writeText(it) }.setLastModified(modification.toEpochMilli())
        }
        val jar = File(directory, "scenarios.jar")
        JarOutputStream(jar.outputStream()).use { output ->
            listOf("scenarios/", "scenarios/sub/", "scenarios/sub/g.yaml", "other/h.yaml").forEach {
                output.putNextEntry(ZipEntry(it).apply { time = modification.toEpochMilli() })
                if (!it.endsWith("/")) output.write(it.toByteArray())
            }
        }

        // when
        val files = URLClassLoader(arrayOf(classes.toURI().toURL(), jar.toURI().toURL()), null).use {
            // Executed twice, to verify that the jar is correctly closed.
            ClasspathDescriptorFiles(it).findAll()
            ClasspathDescriptorFiles(it).findAll()
        }

        // then
        assertThat(files.map { it.content })
            .containsExactly("scenarios/a/c.JSON", "scenarios/b.yaml", "scenarios/d.yml", "scenarios/sub/g.yaml")
        assertThat(files[1].name).isEqualTo(File(classes, "scenarios/b.yaml").absolutePath)
        assertThat(files[3]).all {
            prop(DescriptorFile::name).all {
                startsWith("jar:file:")
                endsWith("scenarios.jar!/scenarios/sub/g.yaml")
            }
            prop(DescriptorFile::lastModified).isEqualTo(modification)
        }
    }
}
