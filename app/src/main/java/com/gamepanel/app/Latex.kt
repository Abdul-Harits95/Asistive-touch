package com.gamepanel.app

/**
 * Mengubah rumus LaTeX di jawaban AI menjadi teks yang enak dibaca di layar HP,
 * mis. `\((4^{-3} \times 2^{-4})^{-2}\)` menjadi `(4⁻³ × 2⁻⁴)⁻²`.
 * Blok kode (```) dibiarkan apa adanya.
 */
object Latex {

    private val SUP = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '−' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
        'a' to 'ᵃ', 'b' to 'ᵇ', 'c' to 'ᶜ', 'd' to 'ᵈ', 'e' to 'ᵉ', 'f' to 'ᶠ', 'g' to 'ᵍ', 'h' to 'ʰ', 'i' to 'ⁱ', 'j' to 'ʲ',
        'k' to 'ᵏ', 'l' to 'ˡ', 'm' to 'ᵐ', 'n' to 'ⁿ', 'o' to 'ᵒ', 'p' to 'ᵖ', 'r' to 'ʳ', 's' to 'ˢ', 't' to 'ᵗ', 'u' to 'ᵘ',
        'v' to 'ᵛ', 'w' to 'ʷ', 'x' to 'ˣ', 'y' to 'ʸ', 'z' to 'ᶻ'
    )

    private val SUB = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄', '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '−' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
        'a' to 'ₐ', 'e' to 'ₑ', 'h' to 'ₕ', 'i' to 'ᵢ', 'j' to 'ⱼ', 'k' to 'ₖ', 'l' to 'ₗ', 'm' to 'ₘ', 'n' to 'ₙ', 'o' to 'ₒ',
        'p' to 'ₚ', 'r' to 'ᵣ', 's' to 'ₛ', 't' to 'ₜ', 'u' to 'ᵤ', 'v' to 'ᵥ', 'x' to 'ₓ'
    )

    private val CMD = mapOf(
        "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓", "ast" to "*",
        "leq" to "≤", "le" to "≤", "geq" to "≥", "ge" to "≥", "neq" to "≠", "ne" to "≠", "approx" to "≈", "equiv" to "≡",
        "infty" to "∞", "pi" to "π", "theta" to "θ", "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ",
        "Delta" to "Δ", "lambda" to "λ", "mu" to "μ", "sigma" to "σ", "Sigma" to "Σ", "omega" to "ω", "Omega" to "Ω",
        "phi" to "φ", "epsilon" to "ε", "rho" to "ρ", "tau" to "τ",
        "sum" to "Σ", "prod" to "∏", "int" to "∫", "partial" to "∂", "nabla" to "∇", "degree" to "°", "circ" to "°",
        "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "Rightarrow" to "⇒", "Leftarrow" to "⇐",
        "leftrightarrow" to "↔", "Leftrightarrow" to "⇔", "implies" to "⇒", "iff" to "⇔",
        "in" to "∈", "notin" to "∉", "subset" to "⊂", "subseteq" to "⊆", "cup" to "∪", "cap" to "∩", "emptyset" to "∅",
        "forall" to "∀", "exists" to "∃", "neg" to "¬", "land" to "∧", "lor" to "∨", "angle" to "∠", "perp" to "⊥",
        "parallel" to "∥", "triangle" to "△", "therefore" to "∴", "because" to "∵",
        "ldots" to "…", "dots" to "…", "cdots" to "⋯", "quad" to " ", "qquad" to "  ", "left" to "", "right" to "",
        "displaystyle" to "", "limits" to ""
    )

    private val BLOCKS = Regex(
        """\\\((.+?)\\\)|\\\[(.+?)\\\]|\$\$(.+?)\$\$|\$([^$\n]*[\\^_{][^$\n]*)\$""",
        RegexOption.DOT_MATCHES_ALL
    )
    private val TEXTCMD = Regex("""\\(?:text|mathrm|mathbf|mathit|textbf|textit|operatorname|boldsymbol|mathbb)\s*\{([^{}]*)\}""")
    private val FRAC = Regex("""\\[dt]?frac\s*\{([^{}]*)\}\s*\{([^{}]*)\}""")
    private val SQRT_N = Regex("""\\sqrt\s*\[([^\]]*)\]\s*\{([^{}]*)\}""")
    private val SQRT = Regex("""\\sqrt\s*\{([^{}]*)\}""")
    private val SQRT_1 = Regex("""\\sqrt\s*([0-9A-Za-z])""")
    private val WORD = Regex("""\\([A-Za-z]+)""")
    private val ESCAPED = Regex("""\\([,;:! %&#_$])""")
    private val SUP_BRACE = Regex("""\^\{([^{}]*)\}""")
    private val SUP_ONE = Regex("""\^([+\-−]?[0-9A-Za-z])""")
    private val SUB_BRACE = Regex("""_\{([^{}]*)\}""")
    private val SUB_ONE = Regex("""_([0-9A-Za-z])""")

    fun convert(src: String): String {
        if (!src.contains('\\') && !src.contains('$') && !src.contains("^{")) return src
        val parts = src.split("```")
        val sb = StringBuilder()
        for ((i, p) in parts.withIndex()) {
            if (i > 0) sb.append("```")
            sb.append(if (i % 2 == 0) text(p) else p)
        }
        return sb.toString()
    }

    private fun text(p: String): String {
        // rumus yang dibungkus \( \), \[ \], $$ $$ atau $ $ dikonversi penuh
        val t = BLOCKS.replace(p) { m ->
            val body = m.groups.drop(1).firstOrNull { it != null }?.value ?: ""
            math(body, full = true)
        }
        // pembuka/penutup yang tidak berpasangan dibuang; sisanya hanya perintah LaTeX yang dikenal dan ^{...}
        return math(t.replace("\\(", "").replace("\\)", "").replace("\\[", "").replace("\\]", ""), full = false)
    }

    private fun wrap(x: String): String {
        val t = x.trim()
        return if (t.isNotEmpty() && t.all { it.isLetterOrDigit() || it == '.' || it == 'ˣ' }) t else "($t)"
    }

    private fun sup(t: String): String {
        val s = t.trim()
        val out = StringBuilder()
        for (c in s) out.append(SUP[c] ?: return if (s.length == 1) "^$s" else "^($s)")
        return out.toString()
    }

    private fun sub(t: String): String {
        val s = t.trim()
        val out = StringBuilder()
        for (c in s) out.append(SUB[c] ?: return if (s.length == 1) "_$s" else "_($s)")
        return out.toString()
    }

    private fun math(s0: String, full: Boolean): String {
        var s = s0
        if (!full && !s.contains('\\') && !s.contains("^{")) return s
        s = s.replace("\\{", "\u0001").replace("\\}", "\u0002")
        s = s.replace("^{\\circ}", "°").replace("^\\circ", "°")
        s = TEXTCMD.replace(s) { it.groupValues[1] }
        repeat(4) {
            s = FRAC.replace(s) { m -> wrap(m.groupValues[1]) + "/" + wrap(m.groupValues[2]) }
            s = SQRT_N.replace(s) { m -> sup(m.groupValues[1]) + "√" + wrap(m.groupValues[2]) }
            s = SQRT.replace(s) { m -> "√" + wrap(m.groupValues[1]) }
        }
        s = SQRT_1.replace(s) { m -> "√" + m.groupValues[1] }
        s = WORD.replace(s) { m ->
            val name = m.groupValues[1]
            CMD[name] ?: if (full) name else m.value
        }
        if (full) {
            s = ESCAPED.replace(s) { m ->
                when (val c = m.groupValues[1]) {
                    "," , ";", ":", " " -> " "
                    "!" -> ""
                    else -> c
                }
            }
            s = s.replace("\\\\", " ")
        }
        s = SUP_BRACE.replace(s) { sup(it.groupValues[1]) }
        if (full) {
            s = SUP_ONE.replace(s) { sup(it.groupValues[1]) }
            s = SUB_BRACE.replace(s) { sub(it.groupValues[1]) }
            s = SUB_ONE.replace(s) { sub(it.groupValues[1]) }
            s = s.replace("{", "").replace("}", "")
        }
        return s.replace("\u0001", "{").replace("\u0002", "}")
    }
}
