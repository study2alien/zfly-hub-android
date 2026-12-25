package com.luckyme258.zflyhub

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.chip.ChipGroup
import com.luckyme258.zflyhub.data.GhClient
import com.luckyme258.zflyhub.data.Issue
import com.luckyme258.zflyhub.ui.Row
import com.luckyme258.zflyhub.ui.RowAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 某个仓库的 issue/PR 列表：三态过滤 + 按页追加（桌面端那套 30 一条 + 「多拉一些」） */
class IssueListActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_REPO = "repo"
        private const val PAGE = 30

        fun intent(ctx: Context, repo: String): Intent =
            Intent(ctx, IssueListActivity::class.java).putExtra(EXTRA_REPO, repo)
    }

    private lateinit var repo: String
    private lateinit var toolbar: MaterialToolbar
    private lateinit var filters: ChipGroup
    private lateinit var refresh: SwipeRefreshLayout
    private lateinit var list: RecyclerView
    private lateinit var empty: TextView

    private lateinit var adapter: RowAdapter
    private val items = ArrayList<Issue>()
    private var state = "all"
    private var page = 1
    private var loading = false
    private var hasMore = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_issue_list)

        repo = intent.getStringExtra(EXTRA_REPO) ?: ""
        toolbar = findViewById(R.id.toolbar)
        filters = findViewById(R.id.filters)
        refresh = findViewById(R.id.refresh)
        list = findViewById(R.id.list)
        empty = findViewById(R.id.empty)

        toolbar.title = repo
        setSupportActionBar(toolbar)
        toolbar.setNavigationIcon(android.R.drawable.ic_menu_revert)
        toolbar.setNavigationOnClickListener { finish() }

        if (SelfTest.navMode) {
            // 自检：等列表加载完，把自己看到的行写进报告，然后再点进第一条详情
            list.postDelayed({
                val sb = StringBuilder("# nav: issue-list\n")
                sb.append("repo=$repo state=$state items=${items.size} hasMore=$hasMore\n")
                items.take(3).forEach { i ->
                    val r = rowOf(i)
                    sb.append("  ${r.title} | ${r.sub} | ${r.tag}\n")
                }
                sb.append(if (items.isEmpty()) "FAIL 列表空\n" else "PASS 列表有内容\n")
                SelfTest.save(this, sb.toString(), "report-list.txt")
                if (items.isNotEmpty()) open(0)
            }, 9000)
        }

        adapter = RowAdapter(onClick = { pos -> open(pos) })
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                if (!rv.canScrollVertically(1)) loadMore()
            }
        })

        filters.setOnCheckedStateChangeListener { _, checked ->
            val id = checked.firstOrNull() ?: R.id.chipAll
            state = when (id) {
                R.id.chipOpen -> "open"
                R.id.chipClosed -> "closed"
                else -> "all"
            }
            reload()
        }

        refresh.setOnRefreshListener { reload() }

        // 无窗自检：`-e check filter` 验三态过滤；`-e check paging` 验触底翻页
        val check = intent?.getStringExtra("check").orEmpty()
        if (check.isNotEmpty()) runCheck(check)

        reload()
    }

    private fun runCheck(tag: String) {
        val sb = StringBuilder("# check: $tag\nrepo=$repo\n")
        fun later(ms: Long, block: () -> Unit) {
            list.postDelayed(block, ms)
        }
        if (tag == "filter") {
            later(6000) {
                sb.append("all n=${items.size} hasMore=$hasMore\n")
                filters.check(R.id.chipClosed)
                later(4500) {
                    sb.append("closed n=${items.size} hasMore=$hasMore\n")
                    if (items.isNotEmpty()) sb.append("  closed[0]=${items[0].state} #${items[0].number}\n")
                    filters.check(R.id.chipOpen)
                    later(4500) {
                        sb.append("open n=${items.size} hasMore=$hasMore\n")
                        if (items.isNotEmpty()) sb.append("  open[0]=${items[0].state} #${items[0].number}\n")
                        filters.check(R.id.chipAll)
                        later(4500) {
                            sb.append("all-again n=${items.size}\n")
                            val closedShown = sb.toString().contains("closed n=0")
                            sb.append(if (closedShown) "WARN closed 为空\n" else "PASS 三态过滤序列完成\n")
                            SelfTest.save(this, sb.toString(), "report-filter.txt")
                            finish()
                        }
                    }
                }
            }
        } else if (tag == "paging") {
            later(6000) {
                sb.append("p1 n=${items.size} hasMore=$hasMore\n")
                loadMore()
                later(5000) {
                    sb.append("p2 n=${items.size} hasMore=$hasMore\n")
                    loadMore()
                    later(5000) {
                        sb.append("p3 n=${items.size} hasMore=$hasMore\n")
                        val nums = items.map { it.number }
                        sb.append("distinct=${nums.toSet().size}/${nums.size}（去重后条数，防止翻页重复）\n")
                        sb.append(if (items.size > 30) "PASS 翻页有增长\n" else "FAIL 翻页没增长\n")
                        SelfTest.save(this, sb.toString(), "report-paging.txt")
                        finish()
                    }
                }
            }
        } else {
            SelfTest.save(this, "# check: $tag\n未知 check 类型\n", "report-check.txt")
            finish()
        }
    }

    private fun reload() {
        val token = Prefs.token(this)
        if (token.isEmpty()) {
            toast("先回首页设 token")
            return
        }
        page = 1
        hasMore = true
        loading = true
        lifecycleScope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) { GhClient(token).issues(repo, state, PAGE, 1) }
            }
            loading = false
            refresh.isRefreshing = false
            res.onSuccess {
                items.clear()
                items.addAll(it)
                hasMore = it.size == PAGE
                render()
            }.onFailure { showError(it) }
        }
    }

    private fun loadMore() {
        if (loading || !hasMore) return
        val token = Prefs.token(this)
        if (token.isEmpty()) return
        loading = true
        val next = page + 1
        lifecycleScope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) { GhClient(token).issues(repo, state, PAGE, next) }
            }
            loading = false
            res.onSuccess {
                page = next
                hasMore = it.size == PAGE
                if (it.isNotEmpty()) {
                    items.addAll(it)
                    adapter.append(it.map { i -> rowOf(i) })
                    empty.visibility = View.GONE
                }
            }.onFailure { showError(it) }
        }
    }

    private fun render() {
        adapter.submit(items.map { rowOf(it) })
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        empty.text = "$repo 没有 $state issue"
    }

    private fun rowOf(i: Issue): Row {
        val tag = buildString {
            if (i.isPr) append("PR · ")
            append(i.state)
        }
        return Row(title = "#${i.number}  ${i.title}", sub = "by ${i.author} · ${i.comments} 条评论", tag = tag)
    }

    private fun open(pos: Int) {
        val i = items.getOrNull(pos) ?: return
        startActivity(IssueDetailActivity.intent(this, repo, i.number))
    }

    private fun showError(t: Throwable) {
        val msg = t.message ?: t.javaClass.simpleName
        empty.visibility = View.VISIBLE
        empty.text = "失败：$msg"
        toast(msg)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
