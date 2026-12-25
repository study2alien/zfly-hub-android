package com.luckyme258.zflyhub

import android.content.Context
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

    /** 给 UI 自检写文件用（装饰树 dump 之类） */
    fun save(ctx: Context, text: String) {
        val f = File(ctx.filesDir, "report.txt")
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
