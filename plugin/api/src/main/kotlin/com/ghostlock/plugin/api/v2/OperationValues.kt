package com.ghostlock.plugin.api.v2

import java.math.BigDecimal
import java.math.BigInteger
import java.util.Collections
import java.util.LinkedHashMap

sealed interface OperationValue {
    data object Null : OperationValue

    data class BooleanValue(
        val value: Boolean,
    ) : OperationValue

    data class SignedIntegerValue(
        val canonicalDecimal: String,
    ) : OperationValue {
        init {
            require(CanonicalOperationNumber.isSignedInteger(canonicalDecimal)) {
                "canonicalDecimal must be a canonical signed integer"
            }
        }
    }

    data class UnsignedIntegerValue(
        val canonicalDecimal: String,
    ) : OperationValue {
        init {
            require(CanonicalOperationNumber.isUnsignedInteger(canonicalDecimal)) {
                "canonicalDecimal must be a canonical unsigned integer"
            }
        }
    }

    data class DecimalValue(
        val canonicalDecimal: String,
    ) : OperationValue {
        init {
            require(CanonicalOperationNumber.isDecimal(canonicalDecimal)) {
                "canonicalDecimal must be a canonical finite decimal"
            }
        }
    }

    data class StringValue(
        val value: String,
    ) : OperationValue {
        init {
            ApiValidation.string(value, "value")
        }
    }

    class BytesValue(value: ByteArray) : OperationValue {
        private val bytes = value.clone()

        val value: ByteArray
            get() = bytes.clone()

        operator fun component1(): ByteArray = value

        fun copy(value: ByteArray = this.value): BytesValue = BytesValue(value)

        override fun equals(other: Any?): Boolean =
            other is BytesValue && bytes.contentEquals(other.bytes)

        override fun hashCode(): Int = bytes.contentHashCode()

        override fun toString(): String = "BytesValue(size=${bytes.size})"
    }

    class ListValue(value: List<OperationValue>) : OperationValue {
        val value: List<OperationValue> = java.util.List.copyOf(value)

        operator fun component1(): List<OperationValue> = value

        fun copy(value: List<OperationValue> = this.value): ListValue = ListValue(value)

        override fun equals(other: Any?): Boolean = other is ListValue && value == other.value

        override fun hashCode(): Int = value.hashCode()

        override fun toString(): String = "ListValue(value=$value)"
    }

    class ObjectValue(value: Map<String, OperationValue>) : OperationValue {
        val value: Map<String, OperationValue>

        init {
            val snapshot = LinkedHashMap<String, OperationValue>()
            value.forEach { (key, child) ->
                ApiValidation.text(key, "object key")
                requireNotNull(child) { "object value must not be null" }
                snapshot[key] = child
            }
            val copy = LinkedHashMap<String, OperationValue>()
            snapshot.entries.sortedWith { left, right -> compareUtf8(left.key, right.key) }
                .forEach { (key, child) ->
                    copy[key] = child
                }
            this.value = Collections.unmodifiableMap(copy)
        }

        operator fun component1(): Map<String, OperationValue> = value

        fun copy(value: Map<String, OperationValue> = this.value): ObjectValue = ObjectValue(value)

        override fun equals(other: Any?): Boolean = other is ObjectValue && value == other.value

        override fun hashCode(): Int = value.hashCode()

        override fun toString(): String = "ObjectValue(value=$value)"
    }
}

private object CanonicalOperationNumber {
    private val signedInteger = Regex("0|-?[1-9][0-9]*")
    private val unsignedInteger = Regex("0|[1-9][0-9]*")
    private val decimal = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?")

    private val signedMinimum = BigInteger.valueOf(Long.MIN_VALUE)
    private val signedMaximum = BigInteger.valueOf(Long.MAX_VALUE)
    private val unsignedMaximum = BigInteger.ONE.shiftLeft(Long.SIZE_BITS).subtract(BigInteger.ONE)

    fun isSignedInteger(value: String): Boolean {
        if (!signedInteger.matches(value)) return false
        val parsed = runCatching { BigInteger(value) }.getOrNull() ?: return false
        return parsed >= signedMinimum && parsed <= signedMaximum
    }

    fun isUnsignedInteger(value: String): Boolean {
        if (!unsignedInteger.matches(value)) return false
        val parsed = runCatching { BigInteger(value) }.getOrNull() ?: return false
        return parsed <= unsignedMaximum
    }

    fun isDecimal(value: String): Boolean {
        if (!decimal.matches(value)) return false
        val parsed = runCatching { BigDecimal(value) }.getOrNull() ?: return false
        val normalized = if (parsed.signum() == 0) "0" else parsed.stripTrailingZeros().toPlainString()
        return value == normalized
    }
}

private fun compareUtf8(left: String, right: String): Int {
    val leftBytes = left.toByteArray(Charsets.UTF_8)
    val rightBytes = right.toByteArray(Charsets.UTF_8)
    val common = minOf(leftBytes.size, rightBytes.size)
    for (index in 0 until common) {
        val comparison = leftBytes[index].toUByte().compareTo(rightBytes[index].toUByte())
        if (comparison != 0) return comparison
    }
    return leftBytes.size.compareTo(rightBytes.size)
}
