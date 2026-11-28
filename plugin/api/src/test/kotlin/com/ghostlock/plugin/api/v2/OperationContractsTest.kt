package com.ghostlock.plugin.api.v2

import java.util.AbstractMap.SimpleImmutableEntry
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OperationContractsTest {
    @Test
    fun fullTypeIdentityIncludesPluginModuleAndClassNameTuple() {
        val left = PluginTypeId("dev.example.left", "main", "com.example.Profile")
        val right = PluginTypeId("dev.example.right", "main", "com.example.Profile")
        val main = PluginTypeId("dev.example", "main", "com.example.Profile")
        val integration = PluginTypeId("dev.example", "integration", "com.example.Profile")

        assertNotEquals(left, right)
        assertNotEquals(main, integration)
        assertNotEquals(
            OperationSurfaceId("dev.example.left", "memory"),
            OperationSurfaceId("dev.example.right", "memory"),
        )
        assertThrows(IllegalArgumentException::class.java) {
            PluginTypeId("dev.example", "main", "Profile")
        }
    }

    @Test
    fun typeAlgebraPreservesNestedCollectionAndReferenceTypes() {
        val profile = PluginTypeId("dev.example", "profile", "dev.example.Profile")
        val nested = OperationType.ListType(
            OperationType.StringMapType(
                OperationType.Builtin(BuiltinOperationType.UINT64, nullable = false),
                nullable = false,
            ),
            nullable = true,
        )

        assertEquals(BuiltinOperationType.UINT64, (((nested.element as OperationType.StringMapType)
            .value) as OperationType.Builtin).kind)
        assertEquals(profile, OperationType.ConfigurationRefType(profile, false).valueType)
        assertEquals(BuiltinOperationType.BYTES, OperationType.Builtin(BuiltinOperationType.BYTES, false).kind)
    }

    @Test
    fun dynamicNumbersRemainExactBeyondJavaScriptNumberRange() {
        val unsigned = OperationValue.UnsignedIntegerValue("18446744073709551615")
        val signed = OperationValue.SignedIntegerValue("-9223372036854775808")

        assertEquals("18446744073709551615", unsigned.canonicalDecimal)
        assertEquals("-9223372036854775808", signed.canonicalDecimal)
        assertThrows(IllegalArgumentException::class.java) {
            OperationValue.UnsignedIntegerValue("01")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OperationValue.SignedIntegerValue("-0")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OperationValue.DecimalValue("1.0")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OperationValue.UnsignedIntegerValue("18446744073709551616")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OperationValue.SignedIntegerValue("9223372036854775808")
        }
    }

    @Test
    fun bytesAndCollectionsAreDefensive() {
        val source = byteArrayOf(1, 2, 3)
        val bytes = OperationValue.BytesValue(source)
        source[0] = 9
        assertArrayEquals(byteArrayOf(1, 2, 3), bytes.value)
        val exposed = bytes.value
        exposed[1] = 9
        assertArrayEquals(byteArrayOf(1, 2, 3), bytes.value)

        val mutable = mutableListOf<OperationValue>(bytes)
        val list = OperationValue.ListValue(mutable)
        mutable.clear()
        assertEquals(1, list.value.size)
    }

    @Test
    fun objectValueValidatesAndPublishesOneCapturedSnapshot() {
        val changing = ChangingMap()
        val value = OperationValue.ObjectValue(changing)

        assertEquals(1, changing.entryReads)
        assertEquals(setOf("safe"), value.value.keys)
    }

    @Test
    fun defensiveValueAndDescriptorClassesRetainDataClassSemantics() {
        val bytes = OperationValue.BytesValue(byteArrayOf(1, 2))
        assertEquals(bytes, bytes.copy())
        assertArrayEquals(byteArrayOf(1, 2), bytes.component1())

        val descriptor = operationDescriptor()
        assertEquals(descriptor, descriptor.copy())
        assertEquals(descriptor.ref, descriptor.component1())

        val surface = OperationSurfaceDescriptor(
            descriptor.ref.surfaceId,
            "surface.attack",
            "dev.example.AttackOperations",
            listOf(descriptor),
        )
        assertEquals(surface, surface.copy())
        assertEquals(surface.operations, surface.component4())
    }

    @Test
    fun operationOutcomeRejectsEveryIllegalEffectPair() {
        ExternalEffectState.entries.forEach { effect ->
            if (effect == ExternalEffectState.UNKNOWN) {
                assertThrows(IllegalArgumentException::class.java) {
                    OperationOutcome.Completed(Unit, effect)
                }
            } else {
                OperationOutcome.Completed(Unit, effect)
            }

            if (effect == ExternalEffectState.APPLIED) {
                assertThrows(IllegalArgumentException::class.java) {
                    OperationOutcome.Failed("failed", "failed", effect)
                }
                assertThrows(IllegalArgumentException::class.java) {
                    OperationOutcome.Cancelled(effect)
                }
            } else {
                OperationOutcome.Failed("failed", "failed", effect)
                OperationOutcome.Cancelled(effect)
            }

            if (effect == ExternalEffectState.HELD || effect == ExternalEffectState.UNKNOWN) {
                OperationOutcome.Unknown("unknown", "unknown", effect)
            } else {
                assertThrows(IllegalArgumentException::class.java) {
                    OperationOutcome.Unknown("unknown", "unknown", effect)
                }
            }
        }
    }

    @Test
    fun operationFactsUseTheSameTerminalEffectMatrix() {
        val ref = OperationRef(
            OperationSurfaceId("dev.example", "attack"),
            OperationId("execute"),
        )
        OperationFact(
            OperationInvocationId(1),
            ref,
            OperationTerminal.REFUSED,
            ExternalEffectState.NONE,
            "input.missing",
        )
        assertThrows(IllegalArgumentException::class.java) {
            OperationFact(
                OperationInvocationId(2),
                ref,
                OperationTerminal.REFUSED,
                ExternalEffectState.HELD,
                "input.missing",
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            OperationFact(
                OperationInvocationId(3),
                ref,
                OperationTerminal.UNKNOWN,
                ExternalEffectState.NONE,
                "process.died",
            )
        }
    }

    @Test
    fun runResourcesExposeChecksBeforeMaterializationWithoutPollingApi() {
        val methods = RunResources::class.java.declaredMethods.associateBy { it.name }

        assertEquals(
            FrozenRefStatus::class.java,
            methods.getValue("checkConfiguration").returnType,
        )
        assertEquals(
            FrozenRefStatus::class.java,
            methods.getValue("checkArtifact").returnType,
        )
        assertEquals(
            setOf("artifact", "checkArtifact", "checkConfiguration", "configuration", "getExecutionDomain"),
            methods.keys,
        )
    }

    @Test
    fun frozenReferencesUseGeneratedKotlinSerialization() {
        val configuration = ConfigurationRef<String>(
            ConfigurationRecordId("profile"),
            ConfigurationTypeId("dev.example", "profile"),
            "11".repeat(32),
        )
        val artifact = ArtifactRef("payload", "ko", "22".repeat(32))

        assertEquals(configuration, Json.decodeFromString<ConfigurationRef<String>>(Json.encodeToString(configuration)))
        assertEquals(artifact, Json.decodeFromString<ArtifactRef>(Json.encodeToString(artifact)))
    }

    @Test
    fun encodedRequestDefensivelyFreezesEnumeratedReferences() {
        val operation = operationDescriptor().ref
        val configuration = ConfigurationRef<String>(
            ConfigurationRecordId("profile"),
            ConfigurationTypeId("dev.example", "profile"),
            "11".repeat(32),
        )
        val artifact = ArtifactRef("payload", "ko", "22".repeat(32))
        val configurations = arrayListOf<ConfigurationRef<*>>(configuration)
        val artifacts = arrayListOf(artifact)
        val encoded = EncodedOperationRequest(
            operation,
            OperationValue.ObjectValue(emptyMap()),
            configurations,
            artifacts,
        )

        configurations.clear()
        artifacts.clear()
        assertEquals(listOf(configuration), encoded.configurationRefs)
        assertEquals(listOf(artifact), encoded.artifactRefs)
        assertThrows(UnsupportedOperationException::class.java) {
            @Suppress("UNCHECKED_CAST")
            (encoded.configurationRefs as MutableList<ConfigurationRef<*>>).clear()
        }
    }

    @Test
    fun descriptorRejectsCrossSurfaceAndDuplicateOperations() {
        val operation = operationDescriptor()
        val surface = operation.ref.surfaceId
        val other = OperationSurfaceId("dev.example", "memory")

        OperationSurfaceDescriptor(
            surface,
            "surface.attack",
            "dev.example.AttackOperations",
            listOf(operation),
        )
        assertThrows(IllegalArgumentException::class.java) {
            OperationSurfaceDescriptor(
                other,
                "surface.memory",
                "dev.example.MemoryOperations",
                listOf(operation),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            OperationSurfaceDescriptor(
                surface,
                "surface.attack",
                "dev.example.AttackOperations",
                listOf(operation, operation),
            )
        }
    }

    private fun operationDescriptor(): OperationDescriptor {
        val surface = OperationSurfaceId("dev.example", "attack")
        val request = OperationType.PluginDto(
            PluginTypeId("dev.example", "main", "dev.example.Request"),
            nullable = false,
        )
        val result = OperationType.PluginDto(
            PluginTypeId("dev.example", "main", "dev.example.Result"),
            nullable = false,
        )
        return OperationDescriptor(
            OperationRef(surface, OperationId("execute")),
            "operation.execute",
            request,
            result,
            setOf(ExecutionDomain.HOST),
        )
    }

    private class ChangingMap : AbstractMap<String, OperationValue>() {
        var entryReads: Int = 0
            private set

        override val entries: Set<Map.Entry<String, OperationValue>>
            get() {
                entryReads++
                val key = if (entryReads == 1) "safe" else ""
                return setOf(SimpleImmutableEntry(key, OperationValue.BooleanValue(true)))
            }
    }
}
