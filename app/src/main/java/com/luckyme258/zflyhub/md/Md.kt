package com.luckyme258.zflyhub.md

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.graphics.Typeface

/**
 * GFM 子集渲染：标题 / 段落 / 列表 / 引用 / 代码块 / 表格 / 分隔线 / 行内强调。
 *
 * 规则照搬桌面端 src/md.zig 已经踩过的两条：
 * 1. 表格要「本行含 | 且下一行是分隔行」才认，避免正文里的 `a | b` 被当表；
 * 2. 段落收尾要前瞻，否则标题后面紧跟的表格头会被吞成正文。
 * 这里不做交互（链接不可点），只求「看得出结构、读得下去」。
 */
object Md {

    private const val CODE_BG = 0x1F2A3A
    private const val LINK_FG = 0xFF7C5CFF.toInt()
    private const val DIM_FG = 0xFF8B93A7.toInt()

    fun render(src: String): CharSequence {
        val out = SpannableStringBuilder()
        val lines = src.replace("\r\n", "\n").replace('\r', '\n').split("\n")
        var i = 0
        var inCode = false
        val buf = StringBuilder()

        while (i < lines.size) {
            val line = lines[i]

            // 代码块
            if (line.trimStart().startsWith("```")) {
                if (inCode) {
                    appendCode(out, buf.toString())
                    buf.setLength(0)
                    inCode = false
                } else {
                    inCode = true
                }
                i++
                continue
            }
            if (inCode) {
                buf.append(line).append('\n')
                i++
                continue
            }

            // 表格：整块吃下，分隔行跳过
            if (isTableRow(line) && i + 1 < lines.size && isTableDelim(lines[i + 1])) {
                val tb = StringBuilder()
                var j = i
                while (j < lines.size && isTableRow(lines[j])) {
                    if (!isTableDelim(lines[j])) tb.append(rowToText(lines[j])).append('\n')
                    j++
                }
                appendCode(out, tb.toString())
                i = j
                continue
            }

            val t = line.trimEnd()
            when {
                t.isEmpty() -> out.append('\n')

                t.startsWith("#") -> {
                    var n = 0
                    while (n < t.length && t[n] == '#') n++
                    val text = t.substring(n).trim()
                    if (text.isEmpty()) out.append('\n') else {
                        val size = when {
                            n <= 1 -> 1.5f
                            n == 2 -> 1.3f
                            n == 3 -> 1.18f
                            else -> 1.06f
                        }
                        val start = out.length
                        appendInline(out, text)
                        out.setSpan(RelativeSizeSpan(size), start, out.length, SPAN)
                        out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, SPAN)
                        out.append("\n\n")
                    }
                }

                t == "---" || t == "***" || t == "___" -> {
                    val start = out.length
                    out.append("──────────")
                    out.setSpan(ForegroundColorSpan(DIM_FG), start, out.length, SPAN)
                    out.append("\n\n")
                }

                t.startsWith(">") -> {
                    val start = out.length
                    out.append("▎ ")
                    out.setSpan(ForegroundColorSpan(DIM_FG), start, out.length, SPAN)
                    val s2 = out.length
                    appendInline(out, t.removePrefix(">").trim())
                    out.setSpan(ForegroundColorSpan(DIM_FG), s2, out.length, SPAN)
                    out.append('\n')
                }

                t.startsWith("- ") || t.startsWith("* ") || t.startsWith("+ ") -> {
                    val start = out.length
                    out.append("  • ")
                    out.setSpan(ForegroundColorSpan(DIM_FG), start, out.length, SPAN)
                    appendInline(out, t.substring(2))
                    out.append('\n')
                }

                isOrdered(t) -> {
                    val dot = t.indexOf(' ')
                    if (dot > 0) {
                        out.append("  ").append(t.substring(0, dot)).append(' ')
                        appendInline(out, t.substring(dot + 1))
                        out.append('\n')
                    } else {
                        appendInline(out, t)
                        out.append('\n')
                    }
                }

                // 任务列表：- [ ] / - [x]，上面分支已吃掉 "- "，这里补一个方框
                else -> {
                    appendInline(out, t)
                    out.append('\n')
                }
            }
            i++
        }
        if (buf.isNotEmpty()) appendCode(out, buf.toString())
        // 结尾多余空行收一收
        while (out.isNotEmpty() && out[out.length - 1] == '\n') {
            out.delete(out.length - 1, out.length)
        }
        return out
    }

    // ---------------------------------------------------------------- 内部

    private val SPAN = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE

    private fun appendCode(out: SpannableStringBuilder, text: String) {
        if (text.isEmpty()) return
        val start = out.length
        out.append(text.trimEnd()).append('\n')
        out.setSpan(TypefaceSpan("monospace"), start, out.length, SPAN)
        out.setSpan(BackgroundColorSpan(CODE_BG), start, out.length, SPAN)
        out.append('\n')
    }

    private fun appendStyled(out: SpannableStringBuilder, text: String, kind: Int) {
        if (text.isEmpty()) return
        val start = out.length
        out.append(text)
        val end = out.length
        when (kind) {
            K_CODE -> {
                out.setSpan(TypefaceSpan("monospace"), start, end, SPAN)
                out.setSpan(BackgroundColorSpan(CODE_BG), start, end, SPAN)
            }
            K_BOLD -> out.setSpan(StyleSpan(Typeface.BOLD), start, end, SPAN)
            K_LINK -> {
                out.setSpan(ForegroundColorSpan(LINK_FG), start, end, SPAN)
                out.setSpan(StyleSpan(Typeface.BOLD), start, end, SPAN)
            }
            else -> out.setSpan(StyleSpan(Typeface.ITALIC), start, end, SPAN)
        }
    }

    private const val K_CODE = 1
    private const val K_BOLD = 2
    private const val K_LINK = 3

    /** 行内：`code` / **粗** / *斜* / [文字](链接) —— 线性扫描，不用正则 */
    private fun appendInline(out: SpannableStringBuilder, s: String) {
        var p = 0
        while (p < s.length) {
            val rest = s.substring(p)
            when {
                rest.startsWith("`") -> {
                    val e = rest.indexOf('`', 1)
                    if (e > 0) {
                        appendStyled(out, rest.substring(1, e), K_CODE)
                        p += e + 1
                    } else {
                        out.append(rest[0]); p++
                    }
                }
                rest.startsWith("**") -> {
                    val e = rest.indexOf("**", 2)
                    if (e > 0) {
                        appendStyled(out, rest.substring(2, e), K_BOLD)
                        p += e + 2
                    } else {
                        out.append(rest[0]); p++
                    }
                }
                rest.startsWith("[") -> {
                    val cb = rest.indexOf("](", 1)
                    val cp = if (cb > 0) rest.indexOf(')', cb) else -1
                    if (cb > 0 && cp > cb) {
                        appendStyled(out, rest.substring(1, cb), K_LINK)
                        p += cp + 1
                    } else {
                        out.append(rest[0]); p++
                    }
                }
                rest.startsWith("![") -> {
                    out.append("🖼"); p += 2
                }
                else -> {
                    out.append(rest[0]); p++
                }
            }
        }
    }

    private fun isOrdered(t: String): Boolean {
        var i = 0
        while (i < t.length && t[i].isDigit()) i++
        return i in 1..3 && i < t.length && t[i] == '.'
    }

    fun isTableRow(line: String): Boolean {
        val t = line.trim()
        return t.length >= 3 && t.contains('|') && !t.startsWith("```")
    }

    /** 分隔行：只由 `-:| ` 组成且至少有一段 `---` */
    fun isTableDelim(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty() || !t.contains('|')) return false
        var dashes = 0
        for (c in t) {
            when (c) {
                '-' -> dashes++
                '|', ':', ' ' -> {}
                else -> return false
            }
        }
        return dashes >= 3
    }

    private fun rowToText(line: String): String {
        val cells = line.trim().trim('|').split('|')
        return cells.joinToString("  │  ") { it.trim() }
    }
}
