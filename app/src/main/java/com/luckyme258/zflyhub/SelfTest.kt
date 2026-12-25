package com.luckyme258.zflyhub

import android.content.Context
import android.view.View
import android.widget.TextView
import android.util.Log
import com.luckyme258.zflyhub.data.GhClient
import com.luckyme258.zflyhub.md.Md
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 无窗自检：`adb shell am start -n com.luckyme258.zflyhub/.MainActivity --es run read`
 *
 * 为什么要有它：手机要全程熄屏，不能靠"看一眼界面对不对"。所有结论必须是程序自己
 * 打到 `files/report.txt` 的数字，取回来逐行念，跟接口实测值对账。
 *
 * 步骤：
 * - `read`：5 个读端点各拉一次，报条数/首条关键字段/正文字节数；
 * - `write`：只跑**无害**写请求——对调用方给的临时 issue 发一条评论、关一次、开一次，
 *   外加一条必然 404 的单条已读（`threads/0`），用来证明 method+headers+错误映射都对，
 *   但不碰用户真实通知状态。
 * - `md`：把一份固定 Markdown 过渲染器，报块数与字符数（渲染器在真机 ART 上跑得通）。
 */
object SelfTest {

    private const val TAG = "ZHUB"
    private const val REPO = "luckyme258/myzig"

    fun run(ctx: Context, token: String, step: String, target: String, repoArg: String, numArg: Long) {
        val sb = StringBuilder()
        val t0 = System.currentTimeMillis()
        fun log(s: String) {
            sb.append(s).append('\n')
            Log.i(TAG, s)
        }

        log("# zfly-hub android self-test")
        log("time=${SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date())}")
        log("step=$step token.len=${token.length} target=$target repo=${if (repoArg.isEmpty()) "$REPO(默认)" else repoArg} num=$numArg")
        if (token.isEmpty()) {
            log("FAIL token 为空：无法继续")
            finish(ctx, sb)
            return
        }

        if (step == "views") {
            // 离屏渲染自检：不依赖屏幕、不依赖 RecyclerView 真的画出来
            runCatching { log(views(ctx, token)) }
                .onFailure { log("FAIL views -> ${it}") }
            finish(ctx, sb)
            return
        }

        val c = GhClient(token)
        val repo = if (repoArg.isNotEmpty()) repoArg else REPO
        var pass = 0
        var fail = 0

        fun check(name: String, block: () -> String) {
            val r = runCatching(block)
            val v = r.getOrNull()
            if (v != null) {
                pass++
                log("PASS $name -> $v")
            } else {
                fail++
                val e = r.exceptionOrNull()
                log("FAIL $name -> ${e?.javaClass?.simpleName}: ${e?.message}")
            }
        }

        // ---------------- 读
        check("GET /user") { c.me() }
        check("GET /user/repos") {
            val rs = c.repos()
            "n=${rs.size} first=${rs.firstOrNull()?.full ?: "-"} private=${rs.firstOrNull()?.priv}"
        }
        var probedNumber = numArg
        check("GET issues(state=all)") {
            val is_ = c.issues(repo, "all", 30, 1)
            val f = is_.firstOrNull()
            if (probedNumber <= 0L) probedNumber = f?.number ?: 0L
            if (probedNumber <= 0) probedNumber = f?.number ?: 0L
            "repo=$repo n=${is_.size} first=#${f?.number} pr=${f?.isPr} closed=${is_.count { it.state == "closed" }}"
        }
        check("GET issues(state=open) 对照") {
            val is_ = c.issues(repo, "open", 30, 1)
            "n=${is_.size}（应 <= all 的条数）"
        }
        if (probedNumber > 0) {
            check("GET issue detail") {
                val d = c.detail(repo, probedNumber)
                "repo=$repo n=#${d.number} state=${d.state} body=${d.body.length}B title.len=${d.title.length}"
            }
            check("GET comments p1") {
                val cs = c.comments(repo, probedNumber, 30, 1)
                "n=${cs.size} c0=${cs.firstOrNull()?.author}:${cs.firstOrNull()?.body?.length ?: 0}B"
            }
            check("GET comments p2（分页可达）") {
                val cs = c.comments(repo, probedNumber, 30, 2)
                "n=${cs.size}"
            }
        }
        check("GET /notifications") {
            val ns = c.notifications()
            "n=${ns.size} unread=${ns.count { it.unread }} first=${ns.firstOrNull()?.repo}#${ns.firstOrNull()?.number}"
        }

        // ---------------- 渲染器
        check("Md.render 固定样本") {
            val src = buildString {
                appendLine("# 标题一")
                appendLine("正文 **粗** 与 `code` 与 [链接](https://example.com)")
                appendLine("- 项一")
                appendLine("- 项二")
                appendLine("> 引用")
                appendLine("```")
                appendLine("val x = 1")
                appendLine("```")
                appendLine("| a | b |")
                appendLine("| --- | --- |")
                appendLine("| 1 | 2 |")
                appendLine("---")
            }
            val sp = Md.render(src)
            "chars=${sp.length} spans=${countSpans(sp)}"
        }

        // ---------------- 写（无害）
        if (step == "write") {
            val parts = target.split(":")
            if (parts.size == 2) {
                val wrepo = parts[0]
                val num = parts[1].toLongOrNull() ?: 0L
                if (num > 0) {
                    check("POST comment 到临时 issue") {
                        c.postComment(wrepo, num, "自检评论：中文 + 引号\" + 换行\n第二行")
                        "ok"
                    }
                    check("PATCH state=closed") {
                        c.setState(wrepo, num, "closed")
                        c.detail(wrepo, num).state
                    }
                    check("PATCH state=open") {
                        c.setState(wrepo, num, "open")
                        c.detail(wrepo, num).state
                    }
                }
            } else {
                log("SKIP 写操作：target 不是 owner/repo:number")
            }
            // 必然 404：证明 method + headers 到了服务端、错误映射也对，但不改任何真实状态
            check("PUT threads/0（应 404）") {
                val r = runCatching { c.markThreadRead("0") }
                val e = r.exceptionOrNull()
                if (e is com.luckyme258.zflyhub.data.GhException) "code=${e.code}" else "unexpected=${e?.javaClass?.simpleName}"
            }
        }

        log("RESULT pass=$pass fail=$fail elapsed=${System.currentTimeMillis() - t0}ms")
        finish(ctx, sb)
    }

    /**
     * 离屏渲染自检：熄屏时 RecyclerView 只有 items 数、children=0（不绘制就不 bind），
     * 所以这里直接把 item_row / item_comment / 详情页布局 inflate 出来，用真实数据 bind，
     * 手动 measure+layout 到 1080 宽，把每个控件的真实尺寸、文字、颜色写进报告。
     */
    fun views(ctx: Context, token: String): String {
        val sb = StringBuilder()
        sb.append("### views 离屏渲染自检\n")
        val gh = com.luckyme258.zflyhub.data.GhClient(token)
        val themed = android.view.ContextThemeWrapper(ctx, R.style.Theme_ZHub)
        val inf = android.view.LayoutInflater.from(themed)
        val W = 1080
        fun mw(w: Int) = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
        fun mh(h: Int) = View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)

        fun hex(c: Int) = "#" + Integer.toHexString(c and 0xFFFFFF).uppercase().padStart(6, '0')

        /** 相对整页的绝对 y：控件 top 只相对父容器，直接比会骗人 */
        fun absY(v: View): Int {
            var y = 0
            var c: View? = v
            while (c != null) {
                y += c.top
                c = c.parent as? View
            }
            return y
        }

        fun dump(v: View, label: String) {
            sb.append(label)
                .append(' ').append(v.measuredWidth).append('x').append(v.measuredHeight)
            (v as? TextView)?.let {
                sb.append(" text=\"").append(it.text.toString().replace("\n", "⏎").take(40)).append('"')
                sb.append(" color=").append(hex(it.currentTextColor))
                sb.append(" size=").append(String.format("%.1f", it.textSize / ctx.resources.displayMetrics.scaledDensity)).append("sp")
            }
            sb.append('\n')
        }

        // 1) 仓库行：拿真实数据 bind
        runCatching {
            val repos = gh.repos()
            val r = repos.first { it.name == "zfly-hub" }.let { x -> repos.firstOrNull { it.full == x.full } ?: x }
            val row = inf.inflate(R.layout.item_row, android.widget.FrameLayout(themed), false)
            row.findViewById<TextView>(R.id.title).text = r.name
            row.findViewById<TextView>(R.id.sub).text = r.full
            row.findViewById<TextView>(R.id.tag).text = buildString {
                if (r.priv) append("private · ")
                if (r.lang.isNotEmpty()) append(r.lang).append(" · ")
                append("★").append(r.stars)
            }
            row.measure(mw(W), mh(0).let { View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED) })
            row.layout(0, 0, row.measuredWidth, row.measuredHeight)
            sb.append("repos n=").append(repos.size).append('\n')
            dump(row, "row/card")
            dump(row.findViewById(R.id.title), "  title")
            dump(row.findViewById(R.id.sub), "  sub")
            dump(row.findViewById(R.id.tag), "  tag")
            // 空副标题/空标签要收起来（GONE），不能留白撑高
            val row2 = inf.inflate(R.layout.item_row, android.widget.FrameLayout(themed), false)
            row2.findViewById<TextView>(R.id.title).text = "只有标题"
            row2.findViewById<TextView>(R.id.sub).visibility = View.GONE
            row2.findViewById<TextView>(R.id.tag).visibility = View.GONE
            row2.measure(mw(W), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            row2.layout(0, 0, row2.measuredWidth, row2.measuredHeight)
            sb.append("row(GONE 双副行) h=").append(row2.measuredHeight)
                .append("  ← 应明显矮于上面那行 h=").append(row.measuredHeight).append('\n')
        }.onFailure { sb.append("row FAIL ").append(it).append('\n') }

        // 2) 评论行 + Markdown 渲染
        runCatching {
            val cs = gh.comments("luckyme258/myzig", 8)
            val c = cs.lastOrNull() ?: cs.firstOrNull()
            val v = inf.inflate(R.layout.item_comment, android.widget.FrameLayout(themed), false)
            if (c != null) {
                v.findViewById<TextView>(R.id.author).text = c.author
                v.findViewById<TextView>(R.id.commentBody).text = Md.render(c.body)
            }
            v.measure(mw(W), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            sb.append("comments n=").append(cs.size).append('\n')
            dump(v.findViewById(R.id.author), "  author")
            dump(v.findViewById(R.id.commentBody), "  commentBody(md)")
        }.onFailure { sb.append("comment FAIL ").append(it).append('\n') }

        // 3) 详情页整页布局：填真实数据后按 1080x2400 排一遍，检查关键控件都非 0
        runCatching {
            val d = gh.detail("luckyme258/myzig", 8)
            val cs = gh.comments("luckyme258/myzig", 8)
            val root = inf.inflate(R.layout.activity_issue_detail, android.widget.FrameLayout(themed), false)
            root.findViewById<TextView>(R.id.title).text = d.title
            root.findViewById<TextView>(R.id.meta).text =
                "#${d.number} · ${d.state} · by ${d.author} · ${d.comments} 条评论 · ${if (d.isPr) "PR" else "Issue"}"
            root.findViewById<TextView>(R.id.body).text = Md.render(d.body)
            root.findViewById<TextView>(R.id.commentsHead).text = "评论 ${cs.size}"
            val box = root.findViewById<android.widget.LinearLayout>(R.id.comments)
            cs.take(3).forEach { c ->
                val v = inf.inflate(R.layout.item_comment, box, false)
                v.findViewById<TextView>(R.id.author).text = c.author
                v.findViewById<TextView>(R.id.commentBody).text = Md.render(c.body)
                box.addView(v)
            }
            root.measure(mw(W), mh(2400))
            root.layout(0, 0, W, 2400)
            sb.append("detail 整页 ").append(root.measuredWidth).append('x').append(root.measuredHeight).append('\n')
            listOf(
                R.id.toolbar to "toolbar", R.id.title to "title", R.id.meta to "meta",
                R.id.body to "body", R.id.commentsHead to "commentsHead",
                R.id.btnCopy to "btnCopy", R.id.btnOpen to "btnOpen",
                R.id.btnState to "btnState", R.id.btnMore to "btnMore",
                R.id.commentInput to "commentInput", R.id.btnSend to "btnSend",
                R.id.comments to "commentsBox",
            ).forEach { (id, nm) ->
                val v = root.findViewById<View>(id)
                sb.append("  ").append(nm).append(' ').append(v.width).append('x').append(v.height)
                sb.append(" @y=").append(absY(v))
                (v as? TextView)?.let { sb.append(" text=\"").append(it.text.toString().replace("\n", "⏎").take(30)).append('"') }
                sb.append(if (v.width > 0 && v.height > 0) "  ok\n" else "  ZERO!\n")
            }
            // 输入框和发送钮必须在同一条底栏上（绝对 y 差小于按钮高）
            val inY = absY(root.findViewById(R.id.commentInput))
            val sendY = absY(root.findViewById(R.id.btnSend))
            sb.append("  输入框 y=").append(inY).append(" 发送钮 y=").append(sendY)
                .append(if (kotlin.math.abs(inY - sendY) < 160) "  同一行 ok\n" else "  不同行!\n")
            // “更多评论”平时 GONE（0x0 是设计），这里手动打开再量一次，证明它本身排得出来
            val more = root.findViewById<View>(R.id.btnMore)
            more.visibility = View.VISIBLE
            root.measure(mw(W), mh(2400))
            root.layout(0, 0, W, 2400)
            sb.append("  btnMore(VISIBLE) ").append(more.width).append('x').append(more.height).append("@y=").append(absY(more))
                .append(if (more.width > 0 && more.height > 0) "  ok 说明平时 0x0 只是 GONE\n" else "  ZERO 真问题!\n")
        }.onFailure { sb.append("detail FAIL ").append(it).append('\n') }

        return sb.toString()
    }
    /** nav 自检的进程内开关：跨 Activity 传递（Intent extra 只给了 MainActivity，子页面靠这个认） */
    var navMode = false

    /** 给 UI 自检写文件用（装饰树 dump 之类） */
    fun save(ctx: Context, text: String, name: String = "report.txt") {
        val f = File(ctx.filesDir, name)
        runCatching { f.writeText(text) }
        Log.i(TAG, "report=${f.absolutePath} bytes=${f.length()}")
        Log.i(TAG, "DONE")
    }

    private fun countSpans(cs: CharSequence): Int {
        val sp = cs as? android.text.Spanned ?: return -1
        return sp.getSpans(0, cs.length, Any::class.java).size
    }

    private fun finish(ctx: Context, sb: StringBuilder) {
        val f = File(ctx.filesDir, "report.txt")
        runCatching { f.writeText(sb.toString()) }
        Log.i(TAG, "report=${f.absolutePath} bytes=${f.length()}")
        Log.i(TAG, "DONE")
    }
}
