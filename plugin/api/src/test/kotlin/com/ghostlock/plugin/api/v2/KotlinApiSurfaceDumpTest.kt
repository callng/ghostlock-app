package com.ghostlock.plugin.api.v2

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KotlinApiSurfaceDumpTest {
    @Test
    fun dumpDistinguishesSuspendNullabilityAndVariance() {
        val approved = KotlinApiSurfaceDump.render(SuspendNullableFixture::class.java)
        val incompatible = KotlinApiSurfaceDump.render(PlainNonNullFixture::class.java)

        assertNotEquals(approved, incompatible)
        assertTrue(approved.contains("KOTLIN_TYPE_PARAMETER 0:T:OUT"))
        assertTrue(approved.contains("kotlin.String?"))
        assertTrue(approved.contains(":suspend=true"))
        assertTrue(incompatible.contains("KOTLIN_TYPE_PARAMETER 0:T:INVARIANT"))
        assertTrue(incompatible.contains("kotlin.String:"))
        assertTrue(incompatible.contains(":suspend=false"))
    }

    @Test
    fun dumpLocksFunctionTypeParameterBounds() {
        val anyBound = KotlinApiSurfaceDump.render(GenericAnyFixture::class.java)
        val textBound = KotlinApiSurfaceDump.render(GenericTextFixture::class.java)

        assertNotEquals(anyBound, textBound)
        assertTrue(anyBound.contains("typeParameters=[0:T:INVARIANT:reified=false:bounds=kotlin.Any]"))
        assertTrue(textBound.contains("typeParameters=[0:T:INVARIANT:reified=false:bounds=kotlin.CharSequence]"))
    }

    @Test
    fun dumpPreservesClassTypeParameterDeclarationOrder() {
        val firstThenSecond = KotlinApiSurfaceDump.render(FirstThenSecond::class.java)
        val secondThenFirst = KotlinApiSurfaceDump.render(SecondThenFirst::class.java)

        assertNotEquals(firstThenSecond, secondThenFirst)
        assertTrue(firstThenSecond.contains("KOTLIN_TYPE_PARAMETER 0:FIRST:"))
        assertTrue(firstThenSecond.contains("KOTLIN_TYPE_PARAMETER 1:SECOND:"))
        assertTrue(secondThenFirst.contains("KOTLIN_TYPE_PARAMETER 0:SECOND:"))
        assertTrue(secondThenFirst.contains("KOTLIN_TYPE_PARAMETER 1:FIRST:"))
    }

    @Test
    fun dumpLocksOperationAnnotationRetentionAndTargets() {
        val surface = KotlinApiSurfaceDump.render(GhostLockOperationSurface::class.java)
        val operation = KotlinApiSurfaceDump.render(GhostLockOperation::class.java)

        assertTrue(surface.contains("KOTLIN_ANNOTATION_RETENTION CLASS"))
        assertTrue(surface.contains("KOTLIN_ANNOTATION_TARGETS TYPE"))
        assertTrue(operation.contains("KOTLIN_ANNOTATION_RETENTION CLASS"))
        assertTrue(operation.contains("KOTLIN_ANNOTATION_TARGETS METHOD"))
    }

    private interface SuspendNullableFixture<out T> {
        suspend fun invoke(value: String?): T
    }

    private interface PlainNonNullFixture<T> {
        fun invoke(value: String): T
    }

    private interface GenericAnyFixture {
        fun <T : Any> invoke(value: T): T
    }

    private interface GenericTextFixture {
        fun <T : CharSequence> invoke(value: T): T
    }

    private interface FirstThenSecond<FIRST, SECOND>

    private interface SecondThenFirst<SECOND, FIRST>
}
