package com.luckyme258.zflyhub

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.luckyme258.zflyhub.data.Comment
import com.luckyme258.zflyhub.data.GhClient
import com.luckyme258.zflyhub.data.IssueDetail
import com.luckyme258.zflyhub.md.Md
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * issue/PR 详情：正文 + 评论 + 三枚动作（复制链接 / 浏览器 / 关·重开）+ 评论输入。
 *
 * 写操作的两条实测口径（见 docs/已探明事实.md）：
 * - 评论走 `POST /issues/{n}/comments`，body 用 JSONObject 转义；
 * - 关/重开走 `PATCH /issues/{n} {"state":…}`，只有自己（或被授权）的仓库能成功，别人仓库 403。
 */
class IssueDetailActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_REPO = "repo"
        private const val EXTRA_NUMBER = "number"
        private const val PAGE = 30

        fun intent(ctx: Context, repo: String, number: Long): Intent =
            Intent(ctx, IssueDetailActivity::class.java)
                .putExtra(EXTRA_REPO, repo)
                .putExtra(EXTRA_NUMBER, number)
    }

    private lateinit var repo: String
    private var number: Long = 0

    private lateinit var toolbar: MaterialToolbar
    private lateinit var title: TextView
    private lateinit var meta: TextView
    private lateinit var body: TextView
    private lateinit var commentsHead: TextView
    private lateinit var comments: LinearLayout
    private lateinit var btnCopy: MaterialButton
    private lateinit var btnOpen: MaterialButton
    private lateinit var btnState: MaterialButton
    private lateinit var btnMore: MaterialButton
    private lateinit var commentInput: TextInputEditText
    private lateinit var btnSend: MaterialButton

    private var detail: IssueDetail? = null
    private val loaded = ArrayList<Comment>()
    private var page = 1
    private var hasMore = false
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_issue_detail)

        repo = intent.getStringExtra(EXTRA_REPO) ?: ""
        number = intent.getLongExtra(EXTRA_NUMBER, 0L)

        toolbar = findViewById(R.id.toolbar)
        title = findViewById(R.id.title)
        meta = findViewById(R.id.meta)
        body = findViewById(R.id.body)
        commentsHead = findViewById(R.id.commentsHead)
        comments = findViewById(R.id.comments)
        btnCopy = findViewById(R.id.btnCopy)
        btnOpen = findViewById(R.id.btnOpen)
        btnState = findViewById(R.id.btnState)
        btnMore = findViewById(R.id.btnMore)
        commentInput = findViewById(R.id.commentInput)
        btnSend = findViewById(R.id.btnSend)

        toolbar.title = repo
        setSupportActionBar(toolbar)
        toolbar.setNavigationIcon(android.R.drawable.ic_menu_revert)
        toolbar.setNavigationOnClickListener { finish() }

        btnCopy.setOnClickListener { copyLink() }
        btnOpen.setOnClickListener { openInBrowser() }
        btnState.setOnClickListener { toggleState() }
        btnMore.setOnClickListener { loadMoreComments() }
        btnSend.setOnClickListener { send() }
        commentInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                send()
                true
            } else {
                false
            }
        }

        loadDetail()
        loadComments(1, replace = true)

        if (intent?.getStringExtra("run") == "nav") {
            body.postDelayed({ navReport() }, 9000)
        }
    }

    // ---------------------------------------------------------------- 读

    private fun loadDetail() {
        val token = Prefs.token(this)
        if (token.isEmpty()) {
            toast("先回首页设 token")
            return
        }
        lifecycleScope.launch {
            val res = runCatching { withContext(Dispatchers.IO) { GhClient(token).detail(repo, number) } }
            res.onSuccess { render(it) }.onFailure { showError(it) }
        }
    }

    /** 自检（`--es run nav` 串到这里）：把详情页真实拿到的内容写进报告 */
    private fun navReport() {
        val sb = StringBuilder("# nav: issue-detail\n")
        sb.append("repo=$repo number=$number\n")
        sb.append("title=${title.text}\n")
        sb.append("meta=${meta.text}\n")
        sb.append("stateBtn=${btnState.text}\n")
        sb.append("bodyChars=${body.text.length}\n")
        sb.append("commentsHead=${commentsHead.text} rows=${comments.childCount}\n")
        sb.append("inputHint=${renderHint()}\n")
        sb.append(if (detail != null) "PASS 详情已渲染\n" else "FAIL 详情为空\n")
        SelfTest.save(this, sb.toString(), "report-detail.txt")
    }

    private fun renderHint(): String = commentInput.hint?.toString() ?: ""

    private fun render(d: IssueDetail) {
        detail = d
        title.text = d.title
        val kind = if (d.isPr) "PR" else "issue"
        meta.text = "#${d.number} · ${d.state} · by ${d.author} · ${d.comments} 条评论 · $kind"
        body.text = if (d.body.isBlank()) "（正文为空）" else Md.render(d.body)
        btnState.text = if (d.state == "open") "关闭" else "重开"
    }

    private fun loadComments(target: Int, replace: Boolean) {
        val token = Prefs.token(this)
        if (token.isEmpty()) return
        if (loading) return
        loading = true
        lifecycleScope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) { GhClient(token).comments(repo, number, PAGE, target) }
            }
            loading = false
            res.onSuccess { list ->
                page = target
                hasMore = list.size == PAGE
                if (replace) {
                    loaded.clear()
                    comments.removeAllViews()
                }
                loaded.addAll(list)
                list.forEach { addCommentView(it) }
                commentsHead.text = "评论 ${loaded.size}"
                btnMore.visibility = if (hasMore) View.VISIBLE else View.GONE
            }.onFailure { showError(it) }
        }
    }

    private fun loadMoreComments() {
        if (loading || !hasMore) return
        btnMore.text = "拉取中…"
        loadComments(page + 1, replace = false)
        btnMore.text = "更多评论"
    }

    private fun addCommentView(c: Comment) {
        val v = layoutInflater.inflate(R.layout.item_comment, comments, false)
        v.findViewById<TextView>(R.id.author).text = if (c.author.isEmpty()) "-" else c.author
        v.findViewById<TextView>(R.id.commentBody).text = Md.render(c.body)
        comments.addView(v)
    }

    // ---------------------------------------------------------------- 写

    private fun send() {
        val text = commentInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            toast("评论是空的，不提交")
            return
        }
        val token = Prefs.token(this)
        if (token.isEmpty()) {
            toast("先回首页设 token")
            return
        }
        btnSend.isEnabled = false
        btnSend.text = "发送中…"
        lifecycleScope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) { GhClient(token).postComment(repo, number, text) }
            }
            btnSend.isEnabled = true
            btnSend.text = "发送"
            res.onSuccess {
                commentInput.setText("")
                toast("评论已发出")
                loadDetail()
                loadComments(1, replace = true)
            }.onFailure { showError(it) }
        }
    }

    private fun toggleState() {
        val d = detail ?: run {
            toast("详情还没到")
            return
        }
        val target = if (d.state == "open") "closed" else "open"
        val token = Prefs.token(this)
        if (token.isEmpty()) return
        btnState.isEnabled = false
        lifecycleScope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) { GhClient(token).setState(repo, number, target) }
            }
            btnState.isEnabled = true
            res.onSuccess {
                toast("已${if (target == "closed") "关闭" else "重开"}")
                loadDetail()
            }.onFailure { showError(it) }
        }
    }

    // ---------------------------------------------------------------- 动作

    private fun link(): String = "https://github.com/$repo/issues/$number"

    private fun copyLink() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("zfly-hub", link()))
        toast("已复制：${link()}")
    }

    private fun openInBrowser() {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link())))
        }.onFailure { toast("没有能打开浏览器的应用") }
    }

    private fun showError(t: Throwable) {
        val msg = t.message ?: t.javaClass.simpleName
        toast(msg)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
