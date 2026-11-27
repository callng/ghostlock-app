package com.ghostlock.plugin.api.v2

import java.lang.annotation.Retention
import java.lang.annotation.Target
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter
import kotlin.reflect.KType
import kotlin.reflect.KTypeParameter
import kotlin.reflect.KVisibility
import kotlin.reflect.full.declaredMemberFunctions
import kotlin.reflect.full.declaredMemberProperties

object KotlinApiSurfaceDump {
    @JvmStatic
    fun append(dump: StringBuilder, type: Class<*>) {
        if (type.getAnnotation(Metadata::class.java) == null) return
        val kotlinType = type.kotlin
        kotlinType.typeParameters.forEachIndexed { index, parameter ->
            dump.append("  KOTLIN_TYPE_PARAMETER ")
                .append(index).append(':')
                .append(renderTypeParameter(parameter))
                .append('\n')
        }
        kotlinType.constructors
            .filter { it.visibility.isPublicApi() }
            .sortedBy(::functionKey)
            .forEach { constructor ->
                dump.append("  KOTLIN_CTOR(")
                    .append(renderParameters(constructor))
                    .append("):typeParameters=")
                    .append(renderTypeParameters(constructor.typeParameters))
                    .append('\n')
            }
        kotlinType.declaredMemberProperties
            .filter { it.visibility.isPublicApi() }
            .sortedBy { it.name }
            .forEach { property ->
                dump.append("  KOTLIN_PROPERTY ")
                    .append(property.name)
                    .append(':').append(renderType(property.returnType))
                    .append('\n')
            }
        kotlinType.declaredMemberFunctions
            .filter { it.visibility.isPublicApi() }
            .sortedBy(::functionKey)
            .forEach { function ->
                dump.append("  KOTLIN_FUNCTION ")
                    .append(function.name)
                    .append('(').append(renderParameters(function)).append(')')
                    .append(':').append(renderType(function.returnType))
                    .append(":suspend=").append(function.isSuspend)
                    .append(":typeParameters=")
                    .append(renderTypeParameters(function.typeParameters))
                    .append('\n')
            }
        if (type.isAnnotation) {
            type.getAnnotation(Retention::class.java)?.let { retention ->
                dump.append("  KOTLIN_ANNOTATION_RETENTION ")
                    .append(retention.value)
                    .append('\n')
            }
            type.getAnnotation(Target::class.java)?.let { target ->
                dump.append("  KOTLIN_ANNOTATION_TARGETS ")
                    .append(target.value.map(Enum<*>::name).sorted().joinToString(","))
                    .append('\n')
            }
        }
    }

    @JvmStatic
    fun render(type: Class<*>): String = buildString {
        KotlinApiSurfaceDump.append(this, type)
    }

    private fun functionKey(function: KFunction<*>): String =
        "${function.name}(${renderParameters(function)}):${renderType(function.returnType)}"

    private fun renderParameters(function: KFunction<*>): String = function.parameters
        .filter { it.kind != KParameter.Kind.INSTANCE }
        .joinToString(",") { parameter ->
            "${parameter.kind}:${parameter.name}:${renderType(parameter.type)}:" +
                "optional=${parameter.isOptional}:vararg=${parameter.isVararg}"
        }

    private fun renderType(type: KType): String = type.toString()

    private fun renderTypeParameters(parameters: List<KTypeParameter>): String = parameters
        .mapIndexed { index, parameter -> "$index:${renderTypeParameter(parameter)}" }
        .joinToString(prefix = "[", postfix = "]")

    private fun renderTypeParameter(parameter: KTypeParameter): String =
        "${parameter.name}:${parameter.variance}:reified=${parameter.isReified}:bounds=" +
            parameter.upperBounds.joinToString("&", transform = ::renderType)

    private fun KVisibility?.isPublicApi(): Boolean =
        this == KVisibility.PUBLIC || this == KVisibility.PROTECTED
}
