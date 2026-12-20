package com.universalfileviewer.engines.text

enum class TokenType { KEYWORD, STRING, COMMENT, NUMBER, TAG, ATTRIBUTE, INSERTED, DELETED, HUNK, META }

/** Half-open character range [start, end) of a line. Text outside any span is plain. */
data class TokenSpan(val start: Int, val end: Int, val type: TokenType)

/** [endState] must be passed as the start state of the next line (multi-line comments/strings). */
class HighlightResult(val spans: List<TokenSpan>, val endState: Int)

interface LineHighlighter {
    fun highlightLine(line: String, startState: Int = STATE_NONE): HighlightResult

    companion object {
        const val STATE_NONE = 0
        /** Lines longer than this are not highlighted (keeps minified files fast). */
        const val MAX_HIGHLIGHT_LINE = 5000
    }
}

/**
 * Describes a language for the generic lexer. This is a deliberately light-weight, line-based
 * lexer (keywords, strings, comments, numbers): fast, safe on malformed input, never throws.
 */
class LanguageSpec(
    val id: String,
    val keywords: Set<String>,
    val lineComments: List<String> = emptyList(),
    val blockComment: Pair<String, String>? = null,
    val stringDelimiters: String = "\"'",
    /** Strings that may span lines (Python triple quotes, Kotlin raw strings, JS template literals). */
    val multiLineStrings: List<String> = emptyList(),
    val ignoreCase: Boolean = false,
    /** Backslash escapes inside single-line strings. */
    val backslashEscapes: Boolean = true,
)

class GenericHighlighter(private val spec: LanguageSpec) : LineHighlighter {

    private val keywords: Set<String> =
        if (spec.ignoreCase) spec.keywords.map { it.lowercase() }.toSet() else spec.keywords

    override fun highlightLine(line: String, startState: Int): HighlightResult {
        if (line.length > LineHighlighter.MAX_HIGHLIGHT_LINE) return HighlightResult(emptyList(), startState)
        val spans = ArrayList<TokenSpan>()
        val n = line.length
        var state = startState
        var i = 0

        while (i < n) {
            if (state == STATE_BLOCK) {
                val close = spec.blockComment!!.second
                val end = line.indexOf(close, i)
                if (end < 0) { spans += TokenSpan(i, n, TokenType.COMMENT); i = n }
                else { spans += TokenSpan(i, end + close.length, TokenType.COMMENT); i = end + close.length; state = LineHighlighter.STATE_NONE }
                continue
            }
            if (state >= STATE_MULTI) {
                val close = spec.multiLineStrings[state - STATE_MULTI]
                val end = line.indexOf(close, i)
                if (end < 0) { spans += TokenSpan(i, n, TokenType.STRING); i = n }
                else { spans += TokenSpan(i, end + close.length, TokenType.STRING); i = end + close.length; state = LineHighlighter.STATE_NONE }
                continue
            }

            val c = line[i]
            if (c.isWhitespace()) { i++; continue }

            val block = spec.blockComment
            if (block != null && line.startsWith(block.first, i)) {
                val end = line.indexOf(block.second, i + block.first.length)
                if (end < 0) { spans += TokenSpan(i, n, TokenType.COMMENT); state = STATE_BLOCK; i = n }
                else { spans += TokenSpan(i, end + block.second.length, TokenType.COMMENT); i = end + block.second.length }
                continue
            }
            if (spec.lineComments.any { line.startsWith(it, i, ignoreCase = spec.ignoreCase) }) {
                spans += TokenSpan(i, n, TokenType.COMMENT); i = n; continue
            }
            val multi = spec.multiLineStrings.indexOfFirst { line.startsWith(it, i) }
            if (multi >= 0) {
                val open = spec.multiLineStrings[multi]
                val end = line.indexOf(open, i + open.length)
                if (end < 0) { spans += TokenSpan(i, n, TokenType.STRING); state = STATE_MULTI + multi; i = n }
                else { spans += TokenSpan(i, end + open.length, TokenType.STRING); i = end + open.length }
                continue
            }
            if (spec.stringDelimiters.indexOf(c) >= 0) {
                var j = i + 1
                while (j < n) {
                    val d = line[j]
                    if (spec.backslashEscapes && d == '\\') j += 2
                    else if (d == c) { j++; break }
                    else j++
                }
                val end = minOf(j, n)
                spans += TokenSpan(i, end, TokenType.STRING); i = end; continue
            }
            if (c.isDigit() || (c == '.' && i + 1 < n && line[i + 1].isDigit())) {
                var j = i + 1
                while (j < n && (line[j].isLetterOrDigit() || line[j] == '.' || line[j] == '_')) j++
                spans += TokenSpan(i, j, TokenType.NUMBER); i = j; continue
            }
            if (c.isLetter() || c == '_' || c == '$') {
                var j = i + 1
                while (j < n && (line[j].isLetterOrDigit() || line[j] == '_' || line[j] == '$')) j++
                val word = line.substring(i, j)
                if ((if (spec.ignoreCase) word.lowercase() else word) in keywords) spans += TokenSpan(i, j, TokenType.KEYWORD)
                i = j; continue
            }
            i++
        }
        return HighlightResult(spans, state)
    }

    private companion object {
        const val STATE_BLOCK = 1
        const val STATE_MULTI = 2
    }
}

/** HTML/XML/SVG: tags, attributes, attribute values, comments. */
class MarkupHighlighter : LineHighlighter {
    override fun highlightLine(line: String, startState: Int): HighlightResult {
        if (line.length > LineHighlighter.MAX_HIGHLIGHT_LINE) return HighlightResult(emptyList(), startState)
        val spans = ArrayList<TokenSpan>()
        val n = line.length
        var state = startState
        var i = 0
        while (i < n) {
            when (state) {
                COMMENT -> {
                    val end = line.indexOf("-->", i)
                    if (end < 0) { spans += TokenSpan(i, n, TokenType.COMMENT); i = n }
                    else { spans += TokenSpan(i, end + 3, TokenType.COMMENT); i = end + 3; state = LineHighlighter.STATE_NONE }
                }
                IN_TAG -> {
                    val c = line[i]
                    when {
                        c.isWhitespace() -> i++
                        c == '"' || c == '\'' -> {
                            val end = line.indexOf(c, i + 1)
                            val e = if (end < 0) n else end + 1
                            spans += TokenSpan(i, e, TokenType.STRING); i = e
                        }
                        c == '>' -> { spans += TokenSpan(i, i + 1, TokenType.TAG); i++; state = LineHighlighter.STATE_NONE }
                        (c == '/' || c == '?') && i + 1 < n && line[i + 1] == '>' -> {
                            spans += TokenSpan(i, i + 2, TokenType.TAG); i += 2; state = LineHighlighter.STATE_NONE
                        }
                        c.isLetter() || c == '_' || c == ':' -> {
                            var j = i + 1
                            while (j < n && (line[j].isLetterOrDigit() || line[j] in "_:.-")) j++
                            spans += TokenSpan(i, j, TokenType.ATTRIBUTE); i = j
                        }
                        else -> i++
                    }
                }
                else -> {
                    val lt = line.indexOf('<', i)
                    if (lt < 0) { i = n } else if (line.startsWith("<!--", lt)) {
                        val end = line.indexOf("-->", lt + 4)
                        if (end < 0) { spans += TokenSpan(lt, n, TokenType.COMMENT); state = COMMENT; i = n }
                        else { spans += TokenSpan(lt, end + 3, TokenType.COMMENT); i = end + 3 }
                    } else {
                        var j = lt + 1
                        if (j < n && (line[j] == '/' || line[j] == '!' || line[j] == '?')) j++
                        while (j < n && (line[j].isLetterOrDigit() || line[j] in "_:.-")) j++
                        spans += TokenSpan(lt, j, TokenType.TAG); i = j; state = IN_TAG
                    }
                }
            }
        }
        return HighlightResult(spans, state)
    }

    private companion object {
        const val COMMENT = 1
        const val IN_TAG = 2
    }
}

/** Unified diffs / patches. */
class DiffHighlighter : LineHighlighter {
    override fun highlightLine(line: String, startState: Int): HighlightResult {
        val type = when {
            line.startsWith("+++") || line.startsWith("---") || line.startsWith("diff ") || line.startsWith("index ") -> TokenType.META
            line.startsWith("@@") -> TokenType.HUNK
            line.startsWith("+") -> TokenType.INSERTED
            line.startsWith("-") -> TokenType.DELETED
            else -> null
        }
        return HighlightResult(if (type == null || line.isEmpty()) emptyList() else listOf(TokenSpan(0, line.length, type)), startState)
    }
}

/** Highlighters for the formats in the registry. Returns null for formats shown as plain text. */
object Highlighters {
    private fun words(s: String) = s.trim().split(Regex("\\s+")).toSet()

    private val cLike = "if else for while do switch case default break continue return goto sizeof typedef struct union enum static extern const volatile inline void char short int long float double signed unsigned auto register"
    private val javaLike = "abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if implements import instanceof int interface long native new package private protected public return short static strictfp super switch synchronized this throw throws transient try void volatile while true false null"

    private val specs: List<LanguageSpec> = listOf(
        LanguageSpec("kotlin", words("package import class interface object fun val var if else when for while do return break continue throw try catch finally is in as by init constructor companion data sealed enum abstract open override private protected public internal suspend inline operator infix lateinit const typealias this super null true false"), listOf("//"), "/*" to "*/", multiLineStrings = listOf("\"\"\"")),
        LanguageSpec("java", words(javaLike), listOf("//"), "/*" to "*/"),
        LanguageSpec("c", words(cLike), listOf("//"), "/*" to "*/"),
        LanguageSpec("c-header", words(cLike), listOf("//"), "/*" to "*/"),
        LanguageSpec("cpp", words("$cLike class namespace template typename public private protected virtual override new delete this using try catch throw nullptr true false bool constexpr noexcept operator"), listOf("//"), "/*" to "*/"),
        LanguageSpec("hpp", words("$cLike class namespace template typename public private protected virtual override new delete this using nullptr true false bool constexpr noexcept operator"), listOf("//"), "/*" to "*/"),
        LanguageSpec("cs", words("abstract as base bool break byte case catch char checked class const continue decimal default delegate do double else enum event explicit extern false finally fixed float for foreach goto if implicit in int interface internal is lock long namespace new null object operator out override params private protected public readonly ref return sbyte sealed short sizeof static string struct switch this throw true try typeof uint ulong unchecked unsafe ushort using var virtual void volatile while async await"), listOf("//"), "/*" to "*/"),
        LanguageSpec("go", words("break case chan const continue default defer else fallthrough for func go goto if import interface map package range return select struct switch type var true false nil"), listOf("//"), "/*" to "*/", "\"'", listOf("`")),
        LanguageSpec("rust", words("as async await break const continue crate dyn else enum extern false fn for if impl in let loop match mod move mut pub ref return self Self static struct super trait true type unsafe use where while"), listOf("//"), "/*" to "*/"),
        LanguageSpec("js", words("async await break case catch class const continue debugger default delete do else export extends false finally for function if import in instanceof let new null of return static super switch this throw true try typeof undefined var void while with yield"), listOf("//"), "/*" to "*/", "\"'", listOf("`")),
        LanguageSpec("ts", words("async await break case catch class const continue default delete do else enum export extends false finally for function if implements import in instanceof interface let namespace new null of private protected public readonly return static super switch this throw true try type typeof undefined var void while yield abstract declare as any number string boolean never unknown"), listOf("//"), "/*" to "*/", "\"'", listOf("`")),
        LanguageSpec("php", words("abstract and array as break case catch class clone const continue declare default do echo else elseif empty extends final finally for foreach function global if implements include interface isset namespace new null or print private protected public require return static switch throw trait try unset use var while yield true false"), listOf("//", "#"), "/*" to "*/"),
        LanguageSpec("py", words("False None True and as assert async await break class continue def del elif else except finally for from global if import in is lambda nonlocal not or pass raise return try while with yield self"), listOf("#"), null, "\"'", listOf("\"\"\"", "'''")),
        LanguageSpec("sh", words("if then else elif fi for while until do done case esac function in select time local export readonly return exit break continue echo cd set unset source alias"), listOf("#")),
        LanguageSpec("bat", words("echo set if else for in do goto call exit rem pause cd dir copy del move type start setlocal endlocal not exist errorlevel"), listOf("REM ", "::"), ignoreCase = true, backslashEscapes = false),
        LanguageSpec("ps1", words("begin break catch class continue data do dynamicparam else elseif end exit filter finally for foreach from function if in param process return switch throw trap try until using var while"), listOf("#"), "<#" to "#>", ignoreCase = true),
        LanguageSpec("sql", words("select from where insert into values update set delete create alter drop table index view database join inner outer left right full on group by order having limit offset union all distinct as and or not null is in like between exists case when then else end primary key foreign references default unique check constraint begin commit rollback"), listOf("--"), "/*" to "*/", "\"'", ignoreCase = true),
        LanguageSpec("css", emptySet(), emptyList(), "/*" to "*/"),
        LanguageSpec("json", words("true false null"), stringDelimiters = "\""),
        LanguageSpec("gltf", words("true false null"), stringDelimiters = "\""),
        LanguageSpec("yaml", words("true false null yes no on off"), listOf("#")),
        LanguageSpec("toml", words("true false"), listOf("#"), multiLineStrings = listOf("\"\"\"", "'''")),
        LanguageSpec("ini", words("true false yes no on off"), listOf(";", "#"), backslashEscapes = false),
        LanguageSpec("cfg", words("true false yes no on off"), listOf(";", "#"), backslashEscapes = false),
        LanguageSpec("conf", words("true false yes no on off"), listOf("#", ";"), backslashEscapes = false),
        LanguageSpec("properties", emptySet(), listOf("#", "!"), stringDelimiters = "", backslashEscapes = false),
        LanguageSpec("env", words("true false"), listOf("#")),
        LanguageSpec("dockerfile", words("FROM RUN CMD LABEL EXPOSE ENV ADD COPY ENTRYPOINT VOLUME USER WORKDIR ARG ONBUILD STOPSIGNAL HEALTHCHECK SHELL AS"), listOf("#")),
        LanguageSpec("makefile", words("ifeq ifneq ifdef ifndef else endif include define endef export override"), listOf("#")),
    )

    private val byId: Map<String, LineHighlighter> = specs.associate { it.id to GenericHighlighter(it) }
    private val markup = MarkupHighlighter()
    private val diff = DiffHighlighter()
    private val aliases = mapOf("jsx" to "js", "tsx" to "ts", "hpp" to "hpp")

    /** @param formatId a `FileFormat.id` from the format registry */
    fun forFormat(formatId: String): LineHighlighter? = when (formatId) {
        "html", "xml", "svg", "dae" -> markup
        "diff" -> diff
        else -> byId[aliases[formatId] ?: formatId]
    }

    /**
     * Highlights consecutive lines, threading the multi-line state through. When starting in the
     * middle of a file the true state is unknown; pass a few hundred preceding lines as [warmUp]
     * (their spans are discarded) to recover multi-line comments and strings.
     */
    fun highlightWindow(highlighter: LineHighlighter, lines: List<String>, warmUp: List<String> = emptyList()): List<List<TokenSpan>> {
        var state = LineHighlighter.STATE_NONE
        for (l in warmUp) state = highlighter.highlightLine(l, state).endState
        return lines.map { l ->
            val r = highlighter.highlightLine(l, state)
            state = r.endState
            r.spans
        }
    }
}
