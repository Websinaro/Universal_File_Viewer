package com.universalfileviewer.core.signatures

/** Matches the signature database against a file's first bytes. Pure and allocation-light. */
object MagicSignatureDetector {

    private enum class PartResult { MATCH, MISMATCH, TRUNCATED }

    /**
     * @param head the first bytes of the file (at most a few tens of KiB)
     * @param fileSize real file size; used to tell "file ends here" from "we only read a prefix"
     */
    fun detect(
        head: ByteArray,
        fileSize: Long,
        rules: List<SignatureRule> = SignatureDatabase.rules,
    ): List<SignatureMatch> {
        if (head.isEmpty()) return emptyList()
        val wholeFileRead = fileSize <= head.size
        val out = ArrayList<SignatureMatch>()
        for (rule in rules) {
            val first = matchPart(head, rule.parts[0], wholeFileRead)
            when (first.result) {
                PartResult.MISMATCH -> continue
                PartResult.TRUNCATED -> out += SignatureMatch(
                    rule,
                    Validation.Invalid("The file ends inside the ${rule.formatId.uppercase()} signature"),
                    truncated = true,
                    matchOffset = first.offset,
                )
                PartResult.MATCH -> {
                    var all = true
                    for (i in 1 until rule.parts.size) {
                        if (matchPart(head, rule.parts[i], wholeFileRead).result != PartResult.MATCH) {
                            all = false
                            break
                        }
                    }
                    if (all) {
                        val validation = rule.validator?.invoke(ValidationContext(head, fileSize, first.offset))
                            ?: Validation.Valid
                        out += SignatureMatch(rule, validation, truncated = false, matchOffset = first.offset)
                    }
                }
            }
        }
        return out
    }

    private class PartMatch(val result: PartResult, val offset: Int)

    private fun matchPart(head: ByteArray, part: SignaturePart, wholeFileRead: Boolean): PartMatch {
        // Windowed parts may start anywhere in [offset, offset + window].
        for (start in part.offset..part.offset + part.window) {
            val available = head.size - start
            if (available >= part.length) {
                if (bytesMatch(head, start, part, part.length)) return PartMatch(PartResult.MATCH, start)
            } else if (start == part.offset && part.offset == 0 && wholeFileRead && available >= 2 &&
                bytesMatch(head, start, part, available)
            ) {
                // The whole file is shorter than the signature, yet every byte present matches.
                return PartMatch(PartResult.TRUNCATED, start)
            } else {
                break
            }
        }
        return PartMatch(PartResult.MISMATCH, part.offset)
    }

    private fun bytesMatch(head: ByteArray, start: Int, part: SignaturePart, count: Int): Boolean {
        val mask = part.mask
        for (i in 0 until count) {
            val m = if (mask == null) 0xFF else mask[i].toInt() and 0xFF
            if ((head[start + i].toInt() and m) != (part.bytes[i].toInt() and m)) return false
        }
        return true
    }
}
