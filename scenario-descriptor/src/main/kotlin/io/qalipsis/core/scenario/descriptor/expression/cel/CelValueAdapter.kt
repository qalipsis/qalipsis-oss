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
import dev.cel.common.types.CelType
import dev.cel.common.types.StructTypeReference
import dev.cel.common.values.CelByteString
import dev.cel.common.values.CelValue
import dev.cel.common.values.CelValueConverter
import dev.cel.common.values.NullValue
import dev.cel.common.values.StructValue
import dev.cel.common.values.preAdapted
import io.micronaut.core.beans.BeanIntrospection
import io.micronaut.core.beans.BeanIntrospector
import io.micronaut.core.beans.BeanProperty
import java.util.Optional

/**
 * Gives CEL a lazy view on the Kotlin objects: the properties are read with the [BeanIntrospection]s,
 * without reflection nor copy, and the containers are converted element by element when they are read.
 *
 * Laziness matters because the input of an expression is often big, for example a whole HTTP response, while the
 * expression reads one field: `input.response.body.items[0].id` reads one item of the list, and none of the others.
 *
 * Conversions to CEL ([toCel]):
 * - `Int`, `Short`, `Byte` become `Long`, `Float` becomes `Double`: CEL only knows 64-bit numbers;
 * - an enum becomes its name, a `Char` a text, a `ByteArray` bytes, an `Optional` its value or `null`;
 * - a `List`, `Collection` or `Array` becomes a [ListView], a `Map` a [MapView];
 * - a `Pair` is an object with the fields `first` and `second`;
 * - a Jackson `JsonNode` becomes the equivalent CEL value, an object node being read field by field;
 * - any other object is readable field by field when its class, a parent class or an interface is
 *   `@Introspected`; else it is given as is to CEL, which cannot read its fields.
 *
 * The result of an expression is converted back into plain Kotlin values ([toKotlin]): `null`, `String`, `Long`,
 * `Double`, `Boolean`, `ByteArray`, lists and maps of them, or the original objects.
 */
internal object CelValueAdapter : CelValueConverter() {

    /**
     * Converts a Kotlin value into a value known by CEL.
     */
    fun toCel(value: Any?): Any = when (value) {
        null -> NullValue.NULL_VALUE
        is String, is Long, is Boolean, is Double, is CelValue, is MapView -> value
        is Int, is Short, is Byte -> (value as Number).toLong()
        is Float -> value.toDouble()
        is Enum<*> -> value.name
        is Char, is StringBuilder -> value.toString()
        is ByteArray -> CelByteString.of(value)
        is JsonNode -> jsonToCel(value)
        is List<*> -> listView(value)
        is Map<*, *> -> MapView(value)
        is Collection<*> -> listView(value.toList())
        is Array<*> -> listView(value.asList())
        is Optional<*> -> toCel(value.orElse(null))
        is Pair<*, *> -> PairValue(value)
        else -> propertiesOf.get(value.javaClass).takeIf { it.isNotEmpty() }?.let { BeanValue(value, it) } ?: value
    }

    /**
     * Converts the result of an expression into plain Kotlin values.
     */
    fun toKotlin(value: Any?): Any? = when (value) {
        is NullValue -> null
        is String, is Long, is Boolean, is Double -> value
        is MapView -> value.source
        is CelByteString -> value.toByteArray()
        is CelValue -> value.value()
        is List<*> -> value.map(::toKotlin)
        is Map<*, *> -> value.entries.associateTo(LinkedHashMap(value.size * 2)) { (k, v) -> toKotlin(k) to toKotlin(v) }
        else -> value
    }

    override fun toRuntimeValue(value: Any): Any = toCel(value)

    // The values are unwrapped once, on the result of the expression.
    override fun maybeUnwrap(value: Any): Any = value

    private val preAdaptedType = preAdapted(emptyList())::class.java

    /**
     * Wraps the list into a [ListView], marked as already adapted: otherwise CEL would convert and copy all the items,
     * even when only one of them is read. A list already marked is returned as is.
     */
    private fun listView(list: List<*>): Any =
        if (list.javaClass === preAdaptedType) list else preAdapted(ListView(list))

    /**
     * Converts a Jackson node: the scalar ones into plain values, the arrays and objects into views read on demand.
     */
    private fun jsonToCel(node: JsonNode): Any = when {
        node.isNull || node.isMissingNode -> NullValue.NULL_VALUE
        node.isTextual -> node.textValue()
        node.isBoolean -> node.booleanValue()
        node.isIntegralNumber -> node.longValue()
        node.isNumber -> node.doubleValue()
        node.isArray -> listView(node.toList())
        node.isObject -> JsonValue(node)
        else -> node.asText()
    }

    private val propertiesOf = object : ClassValue<Map<String, BeanProperty<Any, Any?>>>() {

        // The result of a step may be an internal implementation of an introspected interface or parent class.
        override fun computeValue(type: Class<*>): Map<String, BeanProperty<Any, Any?>> {
            val hierarchy = generateSequence(type as Class<*>?) { it.superclass }.flatMap { sequenceOf(it) + interfacesOf(it) }
            return hierarchy.mapNotNull { BeanIntrospector.SHARED.findIntrospection(it).orElse(null) }
                .firstOrNull()
                ?.let { introspection ->
                    @Suppress("UNCHECKED_CAST")
                    (introspection as BeanIntrospection<Any>).beanProperties.filterNot { it.isWriteOnly }
                        .associate { it.name to it as BeanProperty<Any, Any?> }
                }.orEmpty()
        }

        /**
         * Returns the interfaces of the type and, recursively, the ones they extend.
         */
        private fun interfacesOf(type: Class<*>): Sequence<Class<*>> =
            type.interfaces.asSequence().flatMap { sequenceOf(it) + interfacesOf(it) }
    }
}

/**
 * Object whose fields are read on demand.
 */
internal abstract class ObjectValue : StructValue<String, Any>() {

    /**
     * Names of the readable fields.
     */
    abstract val names: Collection<String>

    abstract fun read(field: String): Any?

    abstract fun has(field: String): Boolean

    override fun select(field: String): Any = if (has(field)) {
        CelValueAdapter.toCel(read(field))
    } else {
        throw NoSuchFieldException("'$field' does not exist in ${value().javaClass.simpleName}")
    }

    override fun find(field: String): Optional<Any> = if (has(field)) {
        Optional.ofNullable(read(field)).map(CelValueAdapter::toCel)
    } else {
        Optional.empty()
    }

    override fun isZeroValue() = false

    override fun celType(): CelType = TYPE

    override fun equals(other: Any?) = other is ObjectValue && value() == other.value()

    override fun hashCode() = value().hashCode()

    override fun toString() = value().toString()

    private companion object {
        val TYPE: CelType = StructTypeReference.create("qalipsis.Object")
    }
}

internal class BeanValue(private val bean: Any, private val properties: Map<String, BeanProperty<Any, Any?>>) : ObjectValue() {

    override val names get() = properties.keys

    override fun value() = bean

    override fun has(field: String) = field in properties

    override fun read(field: String): Any? = properties.getValue(field).get(bean)

    override fun select(field: String): Any {
        val property = properties[field]
            ?: throw NoSuchFieldException("'$field' does not exist in ${bean.javaClass.simpleName}")
        return CelValueAdapter.toCel(property.get(bean))
    }
}

internal class PairValue(private val pair: Pair<*, *>) : ObjectValue() {

    override val names = listOf("first", "second")

    override fun value() = pair

    override fun has(field: String) = field == "first" || field == "second"

    override fun read(field: String) = if (field == "first") pair.first else pair.second
}

internal class JsonValue(private val node: JsonNode) : ObjectValue() {

    override val names get() = node.fieldNames().asSequence().toList()

    override fun value() = node

    override fun has(field: String) = node.has(field)

    override fun read(field: String): Any? = node.get(field)
}

/**
 * View on a list, converting the elements when they are read.
 */
internal class ListView(private val source: List<*>) : AbstractList<Any>(), RandomAccess {

    override val size get() = source.size

    override fun get(index: Int): Any = CelValueAdapter.toCel(source[index])
}

/**
 * View on a map, converting the values when they are read. The integers of CEL are always [Long]s.
 *
 * CEL only accepts texts, integers and booleans as keys: the other keys, such as enums or the identifiers of columns
 * of a database driver, are exposed and searched by their name, so that `input.value.device_name` reads the value of
 * a key whose `toString()` is `device_name`.
 */
internal class MapView(val source: Map<*, *>) : AbstractMap<Any, Any>() {

    override val entries: Set<Map.Entry<Any, Any>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        source.entries.mapTo(LinkedHashSet(source.size * 2)) { (key, value) ->
            java.util.AbstractMap.SimpleImmutableEntry(keyToCel(key), CelValueAdapter.toCel(value))
        }
    }

    /**
     * Keys of the [source] that CEL cannot use as such, indexed by their name.
     */
    private val keysByName: Map<String, Any> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        source.keys.filterNotNull().filterNot(::isCelKey).associateBy(::nameOf)
    }

    override val size get() = source.size

    override fun containsKey(key: Any) = keyOf(key) != null

    override fun get(key: Any): Any? = keyOf(key)?.let { CelValueAdapter.toCel(source[it]) }

    /**
     * Returns the key as it is in the [source], or `null` when it is absent.
     *
     * CEL only knows the integers as [Long], while the keys of a Kotlin map are often [Int]: `1L` and `1` are different
     * keys, so that the second one is searched when the first one is absent.
     */
    private fun keyOf(key: Any): Any? = when {
        source.containsKey(key) -> key
        key is Long && key in Int.MIN_VALUE..Int.MAX_VALUE -> key.toInt().takeIf(source::containsKey)
        key is String -> keysByName[key]
        else -> null
    }

    private fun keyToCel(key: Any?): Any = if (key == null || isCelKey(key)) CelValueAdapter.toCel(key) else nameOf(key)

    private fun isCelKey(key: Any) = key is String || key is Boolean || key is Long || key is Int || key is Short || key is Byte

    private fun nameOf(key: Any) = if (key is Enum<*>) key.name else key.toString()
}
