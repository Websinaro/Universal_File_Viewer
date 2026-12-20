package com.universalfileviewer.core.signatures

/**
 * One byte pattern at a fixed offset. If [mask] is given, only the bits set in the mask are
 * compared. If [window] > 0 the pattern may start anywhere in `offset .. offset + window`
 * (used for PDF, which tolerates junk before the header).
 */
class SignaturePart(
    val offset: Int,
    val bytes: ByteArray,
    val mask: ByteArray? = null,
    val window: Int = 0,
) {
    init {
        require(offset >= 0) { "offset must not be negative" }
        require(bytes.isNotEmpty()) { "pattern must not be empty" }
        require(mask == null || mask.size == bytes.size) { "mask and pattern must have the same length" }
        require(window >= 0) { "window must not be negative" }
    }

    val length: Int get() = bytes.size

    /** Number of bits that must match; a measure of how specific the pattern is. */
    val fixedBits: Int
        get() = if (mask == null) bytes.size * 8 else mask.sumOf { Integer.bitCount(it.toInt() and 0xFF) }
}

sealed interface Validation {
    data object Valid : Validation
    data class Invalid(val reason: String) : Validation
}

/** What a validator gets to look at. [head] is at most the first 64 KiB, [fileSize] the real size. */
class ValidationContext(
    val head: ByteArray,
    val fileSize: Long,
    /** Where the first signature part actually matched (non-zero only for windowed patterns). */
    val matchOffset: Int,
)

typealias HeaderValidator = (ValidationContext) -> Validation

/**
 * A signature: all [parts] must match. A matching signature is only a claim; the optional
 * [validator] checks that the header is structurally sane.
 */
class SignatureRule(
    val formatId: String,
    val parts: List<SignaturePart>,
    val validator: HeaderValidator? = null,
    /** Force "weak" status for patterns that are short or low-entropy. */
    val weak: Boolean = false,
) {
    init {
        require(parts.isNotEmpty()) { "a rule needs at least one part" }
    }

    val fixedBits: Int get() = parts.sumOf { it.fixedBits }

    /** Weak signatures (fewer than 32 fixed bits, or flagged) are not trusted on their own. */
    val isWeak: Boolean get() = weak || fixedBits < 32
}

class SignatureMatch(
    val rule: SignatureRule,
    val validation: Validation,
    /** The file ends inside the signature (all available bytes match). */
    val truncated: Boolean,
    val matchOffset: Int,
) {
    val formatId: String get() = rule.formatId
    val isValid: Boolean get() = !truncated && validation is Validation.Valid
    val isStrong: Boolean get() = !rule.isWeak
}
