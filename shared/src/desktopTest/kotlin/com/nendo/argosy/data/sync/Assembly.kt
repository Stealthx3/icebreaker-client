package com.nendo.argosy.data.sync

import io.mockk.mockkClass
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import kotlin.reflect.KClass

/**
 * Builds injected classes from real [parts], matched by constructor type. A type without a part
 * is a relaxed mock, shared by every class built here.
 */
class Assembly(vararg parts: Any) {
    private val parts = parts.toMutableList()

    fun add(part: Any) {
        parts += part
    }

    fun copyTo(other: Assembly) = parts.forEach(other::add)

    inline fun <reified T : Any> build(): T = build(T::class).also(::add)

    fun <T : Any> build(type: KClass<T>): T {
        val constructor = type.java.constructors.maxBy { it.parameterCount }
        val arguments = constructor.genericParameterTypes.map(::argument)
        return type.java.cast(constructor.newInstance(*arguments.toTypedArray()))
    }

    private fun argument(type: Type): Any {
        if (type is ParameterizedType && type.rawType == dagger.Lazy::class.java) {
            val part = type.actualTypeArguments.single()
            return dagger.Lazy { partOf(part) }
        }
        return partOf(type)
    }

    private fun partOf(type: Type): Any {
        val raw = (if (type is ParameterizedType) type.rawType else type) as Class<*>
        return parts.firstOrNull { raw.isInstance(it) } ?: mockkClass(raw.kotlin, relaxed = true).also(::add)
    }
}
