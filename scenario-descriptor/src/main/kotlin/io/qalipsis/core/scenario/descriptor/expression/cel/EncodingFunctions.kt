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

package io.qalipsis.core.scenario.descriptor.expression.cel

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.jsonMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.CRC32
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The functions accept bytes, or any value whose text is encoded in UTF-8.
 *
 * | Function                              | Example                                | Result                                      |
 * |---------------------------------------|----------------------------------------|---------------------------------------------|
 * | `base64(x)`                           | `base64("user:pass")`                  | `"dXNlcjpwYXNz"`                            |
 * | `base64Decode(s)`                     | `toString(base64Decode("YWJj"))`       | `"abc"`, the function returning bytes       |
 * | `hex(x)`, `hexDecode(s)`              | `hex("abc")`                           | `"616263"`, `hexDecode` returning bytes     |
 * | `urlEncode(s)`, `urlDecode(s)`        | `urlEncode("a b&c")`                   | `"a%20b%26c"`                               |
 * | `md5(x)`, `sha1(x)`, `sha256(x)`      | `md5("abc")`                           | the hash in hexadecimal                     |
 * | `hmacSha256(key, x)`                  | `hmacSha256(secret("key"), toJson(x))` | the signature in hexadecimal                |
 * | `hash(x)`                             | `hash(input.id) % 10`                  | a positive integer, stable between the runs |
 */
internal val encodingFunctions: List<LibraryFunction> = listOf(
    LibraryFunction("base64", 1..1) { Base64.getEncoder().encodeToString(bytes(it[0]!!)) },
    LibraryFunction("base64Decode", 1..1) { Base64.getDecoder().decode(it.text(0)) },
    LibraryFunction("hex", 1..1) { hex(bytes(it[0]!!)) },
    LibraryFunction("hexDecode", 1..1) { arguments ->
        val text = arguments.text(0)
        require(text.length % 2 == 0) { "The length of an hexadecimal text should be even" }
        text.chunked(2) { it.toString().toInt(HEX_RADIX).toByte() }.toByteArray()
    },
    // A plus sign is only a space in the parameters of a URL, while %20 is valid everywhere.
    LibraryFunction("urlEncode", 1..1) { URLEncoder.encode(it.text(0), Charsets.UTF_8).replace("+", "%20") },
    LibraryFunction("urlDecode", 1..1) { URLDecoder.decode(it.text(0), Charsets.UTF_8) },
    LibraryFunction("md5", 1..1) { digest("MD5", it[0]!!) },
    LibraryFunction("sha1", 1..1) { digest("SHA-1", it[0]!!) },
    LibraryFunction("sha256", 1..1) { digest("SHA-256", it[0]!!) },
    LibraryFunction("hmacSha256", 2..2) { arguments ->
        val mac = Mac.getInstance(HMAC_SHA_256)
        mac.init(SecretKeySpec(bytes(arguments[0]!!), HMAC_SHA_256))
        hex(mac.doFinal(bytes(arguments[1]!!)))
    },
    LibraryFunction("hash", 1..1) { arguments -> CRC32().apply { update(bytes(arguments[0]!!)) }.value }
)

private const val HEX_RADIX = 16

private const val HMAC_SHA_256 = "HmacSHA256"

/**
 * Returns the hash of the value in hexadecimal.
 *
 * @param algorithm name of the algorithm, as known by [MessageDigest]
 */
private fun digest(algorithm: String, value: Any) = hex(MessageDigest.getInstance(algorithm).digest(bytes(value)))

/**
 * Writes the bytes in hexadecimal, with two lowercase digits by byte.
 */
private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

/**
 * | Function            | Example                                  | Result                                             |
 * |---------------------|------------------------------------------|----------------------------------------------------|
 * | `toJson(x)`         | `toJson({"id": 1})`                      | `{"id":1}` as a text, the dates being in ISO-8601  |
 * | `fromJson(s)`       | `fromJson(input.body).items[0].id`       | the maps, lists and values described by the text   |
 * | `jsonPath(x, path)` | `jsonPath(input.body, "$.items[*].id")`  | the value, or the list of values when `*` is used  |
 *
 * `toJson(null)` is the text `null`. The argument of `jsonPath` is either a JSON text, or an object already converted.
 * See [ValuePath] for the syntax of the paths.
 */
internal val jsonFunctions: List<LibraryFunction> = listOf(
    LibraryFunction("toJson", 1..1, acceptsNull = true) { mapper.writeValueAsString(CelValueAdapter.toKotlin(it[0])) },
    LibraryFunction("fromJson", 1..1) { fromJson(it[0]!!) },
    LibraryFunction("jsonPath", 2..2) { arguments ->
        val root = arguments[0]!!.let { if (it is String) CelValueAdapter.toCel(fromJson(it)) else it }
        ValuePath.of(arguments.text(1)).read(root)
    }
)

private val mapper = jsonMapper {
    addModule(kotlinModule())
    addModule(JavaTimeModule())
    disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
}

/**
 * Reads a JSON text or bytes. The result remains a tree of nodes, whose values are only converted when they are read.
 */
private fun fromJson(value: Any): JsonNode = mapper.readTree(text(value))
