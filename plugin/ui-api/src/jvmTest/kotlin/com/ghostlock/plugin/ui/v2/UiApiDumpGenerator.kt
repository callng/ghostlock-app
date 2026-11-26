package com.ghostlock.plugin.ui.v2

import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Type
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter
import kotlin.reflect.KType
import kotlin.reflect.full.declaredMemberFunctions
import kotlin.reflect.full.declaredMemberProperties
import kotlin.reflect.full.primaryConstructor

private const val PACKAGE_PATH = "com/ghostlock/plugin/ui/v2"
private const val PACKAGE_NAME = "com.ghostlock.plugin.ui.v2"

fun main(args: Array<String>) {
    require(args.size == 2) { "expected classes directory and output path" }
    val packageDirectory = Path.of(args[0]).resolve(PACKAGE_PATH)
    val types = Files.walk(packageDirectory).use { files ->
        files.filter { it.name.endsWith(".class") }
            .map { packageDirectory.relativize(it).toString()
                .removeSuffix(".class")
                .replace(File.separatorChar, '.') }
            .map { Class.forName("$PACKAGE_NAME.$it") }
            .filter { Modifier.isPublic(it.modifiers) }
            .sorted(compareBy(Class<*>::getName))
            .toList()
    }
    val dump = buildString {
        append("# GhostLock plugin UI API v2 public JVM ABI\n")
        types.forEach { dumpType(it) }
    }
    val output = Path.of(args[1])
    Files.createDirectories(output.parent)
    Files.writeString(output, dump, StandardCharsets.UTF_8)
}

private fun StringBuilder.dumpType(type: Class<*>) {
    append("\nTYPE ${type.name} ${kind(type)} ${modifiers(type.modifiers)}\n")
    type.genericSuperclass?.takeIf { it != Any::class.java }?.let {
        append("  EXTENDS ${name(it)}\n")
    }
    type.genericInterfaces.map(::name).sorted().takeIf { it.isNotEmpty() }?.let {
        append("  IMPLEMENTS ${it.joinToString(",")}\n")
    }
    if (type.isEnum) {
        append("  ENUM_CONSTANTS ${type.enumConstants.joinToString(",")}\n")
    }
    type.declaredFields.filter(::publicOrProtected).sortedBy(Field::getName).forEach { field ->
        append("  FIELD ${modifiers(field.modifiers)} ${name(field.genericType)} ${field.name}")
        if (Modifier.isStatic(field.modifiers) && Modifier.isFinal(field.modifiers) &&
            (field.type.isPrimitive || field.type == String::class.java)) {
            append("=${field.get(null)}")
        }
        append('\n')
    }
    type.declaredConstructors.filter(::publicOrProtected)
        .sortedBy(::constructorKey).forEach { constructor ->
            append("  CTOR ${modifiers(constructor.modifiers)} ${type.simpleName}(")
            append(parameters(constructor.genericParameterTypes))
            append(")${exceptions(constructor.genericExceptionTypes)}\n")
        }
    type.declaredMethods.filter(::publicOrProtected)
        .filterNot { it.isSynthetic || it.isBridge }
        .sortedBy(::methodKey).forEach { method ->
            append("  METHOD ${modifiers(method.modifiers)} ${name(method.genericReturnType)} ${method.name}(")
            append(parameters(method.genericParameterTypes))
            append(")${exceptions(method.genericExceptionTypes)}\n")
        }
    dumpKotlinSurface(type)
}

private fun StringBuilder.dumpKotlinSurface(type: Class<*>) {
    val kotlin = type.kotlin
    kotlin.primaryConstructor?.let { constructor ->
        append("  KOTLIN_CTOR")
        kotlinParameters(constructor).takeIf(String::isNotEmpty)?.let { append(' ').append(it) }
        append('\n')
    }
    kotlin.declaredMemberProperties.sortedBy { it.name }.forEach { property ->
        append("  KOTLIN_PROPERTY ${property.name}:${kotlinType(property.returnType)}\n")
    }
    kotlin.declaredMemberFunctions.sortedWith(compareBy({ it.name }, { kotlinParameters(it) }))
        .forEach { function ->
            append("  KOTLIN_FUNCTION ${function.name}(")
            append(kotlinParameters(function))
            append("):${kotlinType(function.returnType)}")
            if (function.isSuspend) append(" suspend")
            append('\n')
        }
}

private fun kotlinParameters(function: KFunction<*>): String = function.parameters
    .filter { it.kind == KParameter.Kind.VALUE }
    .joinToString(",") { "${it.name}:${kotlinType(it.type)}" }

private fun kotlinType(type: KType): String = type.toString()

private fun kind(type: Class<*>): String = when {
    type.isAnnotation -> "annotation"
    type.isEnum -> "enum"
    type.isInterface -> "interface"
    else -> "class"
}

private fun modifiers(value: Int): String = Modifier.toString(
    value and (Modifier.PUBLIC or Modifier.PROTECTED or Modifier.ABSTRACT or
        Modifier.STATIC or Modifier.FINAL),
)

private fun publicOrProtected(value: Int): Boolean =
    Modifier.isPublic(value) || Modifier.isProtected(value)

private fun publicOrProtected(value: Field): Boolean = publicOrProtected(value.modifiers)
private fun publicOrProtected(value: Constructor<*>): Boolean = publicOrProtected(value.modifiers)
private fun publicOrProtected(value: Method): Boolean = publicOrProtected(value.modifiers)
private fun constructorKey(value: Constructor<*>): String = parameters(value.parameterTypes)
private fun methodKey(value: Method): String =
    "${value.name}(${parameters(value.parameterTypes)}):${name(value.returnType)}"
private fun parameters(types: Array<out Type>): String = types.joinToString(",", transform = ::name)
private fun exceptions(types: Array<out Type>): String =
    if (types.isEmpty()) "" else " throws ${types.map(::name).sorted().joinToString(",")}"
private fun name(type: Type): String = type.typeName
