package com.universalfileviewer.core.detection

/** Content-based hints for text files. Only looks at the first few KiB. */
object TextSniffer {

    /** @return the id of the format the text *looks like*, or null. */
    fun sniff(text: String): String? {
        val t = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (t.isEmpty()) return null
        val lower = t.take(512).lowercase()

        return when {
            t.startsWith("<?xml") -> when {
                t.take(2000).contains("<svg") -> "svg"
                t.take(2000).contains("<COLLADA") -> "dae"
                else -> "xml"
            }
            lower.startsWith("<svg") -> "svg"
            lower.startsWith("<!doctype html") || lower.startsWith("<html") -> "html"
            t.startsWith("<COLLADA") -> "dae"
            t.startsWith("#!") -> shebang(t.lineSequence().first())
            looksLikeJson(t) -> if (t.take(4096).contains("\"asset\"") && t.take(4096).contains("\"version\"")) "gltf" else "json"
            t.startsWith("solid") && t.take(4096).contains("facet") -> "stl"
            looksLikeObj(t) -> "obj"
            else -> null
        }
    }

    /** Strict-ish: "[section]" (INI/TOML) and "{{template}}" must not pass. */
    fun looksLikeJson(t: String): Boolean {
        val first = t.firstOrNull() ?: return false
        val rest = t.drop(1).trimStart()
        return when (first) {
            '{' -> rest.startsWith("\"") || rest.startsWith("}")
            '[' -> rest.startsWith("{") || rest.startsWith("[") || rest.startsWith("\"") || rest.startsWith("]") ||
                rest.firstOrNull()?.let { it == '-' || it.isDigit() } == true ||
                rest.startsWith("true") || rest.startsWith("false") || rest.startsWith("null")
            else -> false
        }
    }

    /** Lenient check used to sanity-check files that already claim to be JSON by extension. */
    fun couldBeJson(t: String): Boolean {
        val s = t.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        val c = s.firstOrNull() ?: return true
        return c == '{' || c == '[' || c == '"' || c == '-' || c.isDigit() ||
            s.startsWith("true") || s.startsWith("false") || s.startsWith("null") || s.startsWith("//") || s.startsWith("/*")
    }

    private fun looksLikeObj(t: String): Boolean {
        var vertices = 0
        var faces = 0
        for (line in t.lineSequence().take(200)) {
            val l = line.trimStart()
            if (l.startsWith("v ")) {
                val parts = l.split(' ', '\t').filter { it.isNotEmpty() }
                if (parts.size >= 4 && parts.drop(1).take(3).all { it.toDoubleOrNull() != null }) vertices++
            } else if (l.startsWith("f ")) faces++
        }
        return vertices >= 3 && faces >= 1
    }

    private fun shebang(line: String): String? {
        val l = line.lowercase()
        return when {
            "python" in l -> "py"
            "node" in l -> "js"
            "php" in l -> "php"
            "pwsh" in l || "powershell" in l -> "ps1"
            "bash" in l || "/sh" in l || "env sh" in l || "zsh" in l -> "sh"
            else -> null
        }
    }
}
