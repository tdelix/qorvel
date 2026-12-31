package io.github.zimbrel.qorvel.tv.ui.text

import java.io.File

/**
 * Finds the literals shown on screen by Compose code: the text of a text call or of a label parameter.
 * Read by HardcodedTextTest. The sources are read without their types: a text kept in a
 * variable first, or returned by a function, is not seen.
 */
object HardcodedText {
    /** Relative to the module directory, the working directory of app-tv's JVM tests. */
    const val SOURCE_DIR = "src"

    /** Calls that show their first argument. */
    internal val TEXT_CALLS = setOf("Text", "BasicText", "AnnotatedString")

    /** Parameters and properties whose value is shown, or read aloud by TalkBack. */
    internal val LABEL_PARAMETERS = setOf(
        "text", "label", "title", "subtitle", "description", "placeholder", "hint", "message",
        "contentDescription", "stateDescription", "paneTitle", "onClickLabel", "onLongClickLabel",
    )

    /** Packages of the two `stringResource` admitted, :resources' and Android's: their own arguments are shown as is. */
    internal val RESOURCE_PACKAGES = setOf("org.jetbrains.compose.resources", "androidx.compose.ui.res")

    // The exceptions. Symbols and digits need no entry: a literal without a letter is never a finding.

    /** The brand is the same in every language. */
    internal val ADMITTED_TEXTS = setOf("QorveL")

    /** The manifest's label; any other Android string would escape the five languages of :resources. */
    internal val ADMITTED_ANDROID_STRINGS = setOf("app_name")

    /** Compose animations take a `label` for the Android Studio inspector, never shown. */
    internal val TOOL_LABEL_CALLS =
        Regex("animate.*|updateTransition|createChildTransition|rememberTransition|rememberInfiniteTransition|AnimatedContent|AnimatedVisibility|Crossfade")

    /** The `message` of an exception goes to the logs. */
    internal val EXCEPTION_CALLS = Regex(".*(?:Exception|Error)")

    private val testSourceSet = Regex("""(?:test|androidTest).*|.*Test|playerContract""")

    /** The Kotlin files that ship: every source set under [root] but those of the tests. */
    fun sources(root: File): List<File> =
        root.listFiles().orEmpty()
            .filterNot { testSourceSet.matches(it.name) }
            .flatMap { set -> set.walk().filter { it.isFile && it.extension == "kt" } }
            .sortedBy { it.path }

    /** One message per literal, naming the file (relative to [root]), the line and the text. */
    fun violations(root: File): List<String> {
        val files = sources(root).associateWith { TokenTree(KotlinLexer(it.readText()).tokens()) }
        val composables = files.values.flatMap(::labelPositions)
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, positions) -> positions.flatten().toSet() }
        return files.flatMap { (file, tree) ->
            val path = file.relativeTo(root).invariantSeparatorsPath
            HardcodedTextScan(tree, composables + TEXT_CALLS.associateWith { setOf(0) }).findings().map { "$path:$it" }
        }
    }

    /** The composables declared in a file, with the positions of their label parameters. */
    private fun labelPositions(tree: TokenTree): List<Pair<String, Set<Int>>> =
        tree.tokens.indices.filter { tree.tokens[it].isName("fun") }.mapNotNull { function ->
            val open = (function + 1 until tree.tokens.size).firstOrNull { tree.tokens[it].isSymbol("(") } ?: return@mapNotNull null
            val name = tree.tokens[open - 1].text
            // Compose names its composables that show something with a capital.
            if (!name.first().isUpperCase()) return@mapNotNull null
            val positions = tree.arguments(open, splitGenerics = false).withIndex()
                .filter { (_, range) -> range.any { tree.tokens[it].text in LABEL_PARAMETERS && tree.tokens[it + 1].isSymbol(":") } }
                .map { it.index }
            name to positions.toSet()
        }
}

/** The tokens of one file, with the bracket that closes each bracket and the one around each token. */
internal class TokenTree(val tokens: List<Token>) {
    private val closing = IntArray(tokens.size) { -1 }
    private val opening = IntArray(tokens.size) { -1 }
    private val around = IntArray(tokens.size) { -1 }

    init {
        val open = ArrayDeque<Int>()
        tokens.forEachIndexed { index, token ->
            if (token.isSymbol(")", "]", "}")) open.removeLastOrNull()?.let {
                closing[it] = index
                opening[index] = it
            }
            around[index] = open.lastOrNull() ?: -1
            if (token.isSymbol("(", "[", "{", KotlinLexer.TEMPLATE_OPEN)) open.addLast(index)
        }
    }

    operator fun get(index: Int): Token? = tokens.getOrNull(index)

    /** The bracket around a token, -1 at the top of the file. */
    fun around(index: Int): Int = around[index]

    /** The name called with the parenthesis [open], before its type arguments if any; null when it calls nothing. */
    fun calledName(open: Int): Int? {
        var name = open - 1
        if (this[name]?.isSymbol(">") == true) {
            var generics = 0
            do {
                if (tokens[name].isSymbol(">")) generics++ else if (tokens[name].isSymbol("<")) generics--
                name--
            } while (generics > 0 && name >= 0)
        }
        return name.takeIf { this[it]?.kind == TokenKind.NAME }
    }

    /** Whether the parenthesis [open] comes right after the condition of an `if`: it groups a branch. */
    fun followsCondition(open: Int): Boolean =
        this[open - 1]?.isSymbol(")") == true && this[opening[open - 1] - 1]?.isName("if") == true

    /** The token after [index], past the bracket it opens if any. */
    fun after(index: Int): Int = (if (closing[index] >= 0) closing[index] else index) + 1

    fun inside(open: Int): IntRange = open + 1 until (if (closing[open] >= 0) closing[open] else tokens.size)

    /** The comma separated arguments of a bracket; the commas of `Map<K, V>` split only a call's. */
    fun arguments(open: Int, splitGenerics: Boolean = true): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var start = open + 1
        var generics = 0
        var index = start
        val end = inside(open).last + 1
        while (index < end) {
            if (!splitGenerics && tokens[index].isSymbol("<")) generics++
            if (!splitGenerics && tokens[index].isSymbol(">")) generics--
            if (generics == 0 && tokens[index].isSymbol(",")) {
                ranges += start until index
                start = index + 1
            }
            index = after(index)
        }
        if (start < end) ranges += start until end
        return ranges
    }
}

/** The findings of one file; [textPositions] gives, for each call that shows a text, the positions of its texts. */
private class HardcodedTextScan(private val tree: TokenTree, private val textPositions: Map<String, Set<Int>>) {
    private val found = sortedSetOf<Int>()
    private val aliases = mutableMapOf<String, String>()
    private val resourceCalls = mutableSetOf<String>()

    fun findings(): List<String> {
        tree.tokens.indices.filter { tree[it]!!.isName("import") }.forEach(::readImport)
        tree.tokens.indices.filter { tree[it]!!.kind == TokenKind.NAME }.forEach { name ->
            readAppended(name)
            readLabel(name)
            readAndroidString(name)
        }
        tree.tokens.indices.filter { tree[it]!!.isSymbol("(") }.forEach(::readCall)
        return found.map { index ->
            val token = tree[index]!!
            val text = if (token.kind == TokenKind.STRING) "\"${token.text}\"" else "R.string.${token.text}"
            "${token.line}: $text is shown on screen, move it to :resources"
        }
    }

    private fun readImport(index: Int) {
        var last = index + 1
        while (tree[last + 1]?.isSymbol(".") == true) last += 2
        val imported = (index + 1..last).mapNotNull { tree[it]?.text }.joinToString("")
        val simpleName = imported.substringAfterLast('.')
        val localName = if (tree[last + 1]?.isName("as") == true) tree[last + 2]!!.text else simpleName
        aliases[localName] = simpleName
        if (imported.substringBeforeLast('.') in HardcodedText.RESOURCE_PACKAGES) {
            resourceCalls += if (simpleName == "*") STRING_RESOURCES else setOf(localName)
        }
    }

    private fun readAppended(name: Int) {
        if (!tree[name]!!.isName("buildAnnotatedString") || tree[name + 1]?.isSymbol("{") != true) return
        tree.inside(name + 1).filter { tree[it]!!.isName("append") && tree[it + 1]?.isSymbol("(") == true }
            .forEach { append -> tree.arguments(append + 1).forEach(::readShown) }
    }

    private fun readCall(open: Int) {
        val called = tree.calledName(open)?.let { tree[it]!!.text } ?: return
        val positions = textPositions[aliases[called] ?: called].orEmpty()
        tree.arguments(open).forEachIndexed { position, argument ->
            val named = tree[argument.first + 1]?.isSymbol("=") == true
            if (called in resourceCalls || (position in positions && !named)) readShown(argument)
        }
    }

    private fun readLabel(name: Int) {
        val isLabel = tree[name]!!.text in HardcodedText.LABEL_PARAMETERS && tree[name + 1]?.isSymbol("=") == true
        if (!isLabel || tree[name - 1]?.isName("val", "var") == true) return
        val around = tree.around(name)
        if (tree[around]?.isSymbol("(") == true) {
            if (!isToolOrLogText(name, around)) readShown(tree.arguments(around).first { name in it }.let { name + 2..it.last })
        } else {
            readShown(name + 2 until endOfStatement(name + 2))
        }
    }

    private fun isToolOrLogText(label: Int, open: Int): Boolean {
        val name = tree.calledName(open) ?: return false
        val call = tree[name]!!.text
        return when (tree[label]!!.text) {
            "label" -> HardcodedText.TOOL_LABEL_CALLS.matches(call)
            "message", "description" -> HardcodedText.EXCEPTION_CALLS.matches(call) || tree[name - 1]?.isSymbol("@") == true
            else -> false
        }
    }

    private fun readAndroidString(name: Int) {
        val isReference = tree[name]!!.isName("R") && tree[name + 1]?.isSymbol(".") == true &&
            tree[name + 2]?.isName("string") == true && tree[name + 3]?.isSymbol(".") == true
        if (isReference && tree[name + 4]?.text !in HardcodedText.ADMITTED_ANDROID_STRINGS) found += name + 4
    }

    /** Where the value assigned from [start] ends: its line, unless an operator or an `else` carries it on. */
    private fun endOfStatement(start: Int): Int {
        var previous = start
        var index = tree.after(start)
        var afterCondition = tree[start]?.isName("if", "when") == true
        while (index < tree.tokens.size) {
            val token = tree[index]!!
            // The last token of the bracket jumped over, if any.
            val before = tree[index - 1]!!
            val carriedOn = afterCondition || before.isSymbol(*OPERATORS) || before.isName("else") ||
                token.isSymbol("?:", ".", "?.", "&&", "||") || token.isName("else")
            if (token.isSymbol(")", "]", "}", ";") || (token.line > before.lastLine && !carriedOn)) return index
            afterCondition = token.isName("if", "when") || (token.isSymbol("(") && tree[previous]!!.isName("if", "when"))
            previous = index
            index = tree.after(index)
        }
        return index
    }

    /** Keeps the literals of a shown expression; a lambda is not a text, its own calls are read for themselves. */
    private fun readShown(expression: IntRange) {
        if (tree[expression.first]?.isSymbol("{") == true) return
        var index = expression.first
        while (index <= expression.last) {
            val token = tree[index]!!
            if (token.kind == TokenKind.STRING && isText(token) && !isCompared(index)) found += index
            // What a call, an index or a condition takes is its own data, not the text shown.
            index = if (token.isSymbol("[") || (token.isSymbol("(") && isCallOrCondition(index))) tree.after(index) else index + 1
        }
    }

    private fun isText(token: Token) =
        token.fixedText.any { it.isLetter() } && token.fixedText !in HardcodedText.ADMITTED_TEXTS

    private fun isCallOrCondition(open: Int): Boolean {
        val before = tree[open - 1] ?: return false
        if (tree.followsCondition(open)) return false
        return (before.kind == TokenKind.NAME && !before.isName("else", "return")) || before.isSymbol(">", ")", "]")
    }

    /** An operand of a comparison or of `in`, or a condition of `when`. */
    private fun isCompared(literal: Int): Boolean {
        var next = literal + 1
        while (tree[next]?.isSymbol(KotlinLexer.TEMPLATE_OPEN) == true) next = tree.after(next)
        if (tree[literal - 1]?.isSymbol(*COMPARISONS) == true || tree[next]?.isSymbol(*COMPARISONS) == true) return true
        val membership = if (tree[next]?.isSymbol("!") == true) next + 1 else next
        if (tree[membership]?.isName("in") == true) return true
        while (tree[next]?.isSymbol(",") == true) {
            next++
            while (next < tree.tokens.size && !tree[next]!!.isSymbol(",", "->", ")", "}")) next = tree.after(next)
        }
        return tree[next]?.isSymbol("->") == true
    }

    private companion object {
        val STRING_RESOURCES = setOf("stringResource", "pluralStringResource")
        val COMPARISONS = arrayOf("==", "!=", "===", "!==")
        val OPERATORS = COMPARISONS + arrayOf("=", "+", "-", "*", "/", "%", "?:", ".", "?.", "&&", "||", "->")
    }
}
