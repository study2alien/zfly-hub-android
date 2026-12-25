package com.luckyme258.zflyhub

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.tabs.TabLayout
import com.luckyme258.zflyhub.data.GhClient
import com.luckyme258.zflyhub.data.Notif
import com.luckyme258.zflyhub.data.Repo
import com.luckyme258.zflyhub.ui.Row
import com.luckyme258.zflyhub.ui.RowAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 首页：仓库 / 通知 两个列表。手机窄屏不适合桌面端的三栏常驻，改成
 * 「首页列表 → issue 列表 → 详情」三层导航，颜色与信息分层照旧。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var toolbar: MaterialToolbar
    private lateinit var tabs: TabLayout
    private lateinit var refresh: SwipeRefreshLayout
    private lateinit var list: RecyclerView
    private lateinit var empty: TextView
    private lateinit var spinner: View
    private lateinit var adapter: RowAdapter

    private var mode = 0 // 0 = 仓库，1 = 通知
    private var repos: List<Repo> = emptyList()
    private var notifs: List<Notif> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        toolbar = findViewById(R.id.toolbar)
        tabs = findViewById(R.id.tabs)
        refresh = findViewById(R.id.refresh)
        list = findViewById(R.id.list)
        empty = findViewById(R.id.empty)
        spinner = findViewById(R.id.spinner)

        setSupportActionBar(toolbar)

        adapter = RowAdapter(
            onClick = { pos -> onRowClick(pos) },
            onLongClick = { pos -> if (mode == 1) markThreadRead(pos) },
        )
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        tabs.addTab(tabs.newTab().setText("仓库"))
        tabs.addTab(tabs.newTab().setText("通知"))
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                mode = tab.position
                invalidateOptionsMenu()
                render()
                if (mode == 0 && repos.isEmpty()) loadRepos()
                if (mode == 1 && notifs.isEmpty()) loadNotifs()
            }

            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {
                if (mode == 0) loadRepos() else loadNotifs()
            }
        })

        refresh.setOnRefreshListener {
            if (mode == 0) loadRepos() else loadNotifs()
        }

        // `--es check filter|paging [-e repo o/r]`：MainActivity 是导出的，由它把自检转进列表页
        val checkMode = intent?.getStringExtra("check").orEmpty()
        if (checkMode.isNotEmpty()) {
            val r = intent?.getStringExtra("repo").orEmpty()
            val go = IssueListActivity.intent(this, if (r.isEmpty()) "luckyme258/myzig" else r)
            go.putExtra("check", checkMode)
            startActivity(go)
            finish()
            return
        }

        // `--es run nav`：模拟用户点第一行仓库 → 进 issue 列表 → 再进第一条详情，各级自己写报告
        val navStep = intent?.getStringExtra("run") == "nav"
        if (navStep) {
            SelfTest.navMode = true
            var tries = 0
            val go = object : Runnable {
                override fun run() {
                    if (repos.isEmpty() && tries < 5 && !isFinishing) {
                        tries++
                        window.decorView.postDelayed(this, 2000)
                        return
                    }
                    if (repos.isEmpty()) {
                        SelfTest.save(this@MainActivity, "# nav: main\nFAIL repos 未加载（n=0，重试 $tries 次）\n", "report-nav.txt")
                    } else {
                        // 优先点一个有 issue 的仓库（blood_ui 这类纯代码仓列表会是空的）
                        val pref = repos.indexOfFirst { it.full == "luckyme258/myzig" }
                        val idx = if (pref >= 0) pref else 0
                        SelfTest.save(
                            this@MainActivity,
                            "# nav: main\nrepos=${repos.size} click=$idx repo=${repos[idx].full}\n",
                            "report-nav.txt",
                        )
                        onRowClick(idx)
                    }
                }
            }
            window.decorView.postDelayed(go, 5000)
        }
        // `--es run notif`：切到通知 Tab → dump 通知行 → 点第一条进详情（走和用户一样的那条路）
        val notifStep = intent?.getStringExtra("run") == "notif"
        if (notifStep) SelfTest.navMode = true
        // `--es run ui`：不跑数据自检，正常走首页加载，8 秒后把自己这棵视图树写进 report
        val uiStep = intent?.getStringExtra("run") == "ui"
        if (!uiStep && !navStep && !notifStep && maybeSelfTest()) return
        if (uiStep && intent?.getStringExtra("token").orEmpty().isNotEmpty()) {
            Prefs.setToken(this, intent?.getStringExtra("token").orEmpty())
        }
        if (!Prefs.hasToken(this)) askToken() else {
            loadRepos()
            if (notifStep) {
                var tries = 0
                var switched = false
                val go = object : Runnable {
                    override fun run() {
                        if (!switched) {
                            switched = true
                            tabs.getTabAt(1)?.select()
                        }
                        if (notifs.isEmpty() && tries < 8 && !isFinishing) {
                            tries++
                            window.decorView.postDelayed(this, 2000)
                            return
                        }
                        val sb = StringBuilder("# notif: main\n")
                        sb.append("mode=$mode notifs=${notifs.size} unread=${notifs.count { it.unread }}\n")
                        notifs.take(3).forEach {
                            sb.append("  ${it.title} | ${it.repo}#${it.number} | ${it.reason} | unread=${it.unread}\n")
                        }
                        sb.append(if (notifs.isEmpty()) "FAIL 通知空（重试 $tries 次）\n" else "PASS 通知有内容\n")
                        SelfTest.save(this@MainActivity, sb.toString(), "report-notif.txt")
                        if (notifs.isNotEmpty()) {
                            val n = notifs[0]
                            if (n.repo.isNotEmpty() && n.number > 0) onRowClick(0)
                            else SelfTest.save(this@MainActivity, "# notif: main\nWARN 首条通知没有 issue 编号，跳过点击\n", "report-notif.txt")
                        }
                    }
                }
                window.decorView.postDelayed(go, 4000)
            }
            if (uiStep) {
                list.postDelayed({
                    tabs.getTabAt(1)?.select()   // 顺带把通知 Tab 也渲染一遍
                    list.postDelayed({
                        tabs.getTabAt(0)?.select()
                        list.postDelayed({ dumpUi() }, 1500)
                    }, 5000)
                }, 8000)
            }
        }
    }

    /**
     * 无窗自检入口：`am start … --es run read|write`。
     * 手机全程熄屏，界面对不对不能靠看——由程序自己把数字写进 files/report.txt。
     * `--es token` 临时给 token（不改用户已存的），`--es target owner/repo:12` 给写操作的靶子。
     */
    /** 把自己的装饰树 dump 成文字：不靠截图、不靠亮屏，宽度/高度/文字/子节点数都是真值 */
    private fun dumpUi() {
        val sb = StringBuilder()
        sb.append("# zfly-hub android ui-dump\n")
        sb.append("time=${java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).format(java.util.Date())}\n")
        fun name(id: Int): String =
            if (id == android.view.View.NO_ID) "-" else runCatching { resources.getResourceEntryName(id) }
                .getOrDefault("0x${Integer.toHexString(id)}")

        fun walk(v: View, depth: Int) {
            val txt = (v as? TextView)?.text?.toString().orEmpty().replace("\n", "⏎")
            sb.append("  ".repeat(depth))
                .append(v.javaClass.simpleName)
                .append(" id=").append(name(v.id))
                .append(" ").append(v.width).append('x').append(v.height)
            if (v.visibility != View.VISIBLE) sb.append(" vis=").append(v.visibility)
            if (txt.isNotEmpty()) sb.append(" text=").append(if (txt.length > 32) txt.substring(0, 32) else txt)
            if (v is RecyclerView) sb.append(" items=").append(v.adapter?.itemCount ?: -1).append(" children=").append(v.childCount)
            sb.append('\n')
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i), depth + 1)
            }
        }

        walk(window.decorView, 0)
        SelfTest.save(this, sb.toString())
        finish()
    }

    private fun maybeSelfTest(): Boolean {
        val step = intent?.getStringExtra("run") ?: return false
        val token = intent?.getStringExtra("token") ?: Prefs.token(this)
        val target = intent?.getStringExtra("target").orEmpty()
        val repo = intent?.getStringExtra("repo").orEmpty()
        val num = intent?.getStringExtra("num")?.toLongOrNull() ?: 0L
        // `--es save 1`：把这次的 token 落到本机（等价于用户手填一次），后续正常启动就用它
        if (intent?.getStringExtra("save") == "1" && token.isNotEmpty()) Prefs.setToken(this, token)
        Thread {
            runCatching { SelfTest.run(this, token, step, target, repo, num) }
            runOnUiThread { finish() }
        }.start()
        return true
    }

    // ---------------------------------------------------------------- 菜单

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.menu_read_all)?.isVisible = (mode == 1)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_token -> {
                askToken()
                return true
            }
            R.id.menu_refresh -> {
                if (mode == 0) loadRepos() else loadNotifs()
                return true
            }
            R.id.menu_read_all -> {
                markAllRead()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    // ---------------------------------------------------------------- token

    private fun askToken() {
        val input = EditText(this)
        input.hint = "ghp_… 或 github_pat_…"
        input.setText(Prefs.token(this))
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val wrap = FrameLayout(this)
        val pad = (16 * resources.displayMetrics.density).toInt()
        wrap.setPadding(pad, pad / 2, pad, 0)
        wrap.addView(input)

        AlertDialog.Builder(this)
            .setTitle("GitHub token")
            .setMessage("只需 repo 权限；通知也能用同一个 token 拉。")
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                Prefs.setToken(this, input.text.toString())
                if (Prefs.hasToken(this)) {
                    loadRepos()
                } else {
                    toast("token 是空的")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------------------------------------------------------- 加载

    private fun setBusy(busy: Boolean) {
        spinner.visibility = if (busy) View.VISIBLE else View.GONE
        if (!busy) refresh.isRefreshing = false
    }

    private fun loadRepos() {
        if (!Prefs.hasToken(this)) {
            askToken()
            return
        }
        val token = Prefs.token(this)
        setBusy(repos.isEmpty())
        lifecycleScope.launch {
            val res = runCatching { withContext(Dispatchers.IO) { GhClient(token).repos() } }
            setBusy(false)
            res.onSuccess {
                repos = it
                toolbar.subtitle = "${it.size} 个仓库"
                render()
            }.onFailure { showError(it) }
        }
    }

    private fun loadNotifs() {
        if (!Prefs.hasToken(this)) {
            askToken()
            return
        }
        val token = Prefs.token(this)
        setBusy(notifs.isEmpty())
        lifecycleScope.launch {
            val res = runCatching { withContext(Dispatchers.IO) { GhClient(token).notifications() } }
            setBusy(false)
            res.onSuccess {
                notifs = it
                tabs.getTabAt(1)?.text = "通知 ${it.count { n -> n.unread }}"
                render()
            }.onFailure { showError(it) }
        }
    }

    /** 通知行长按：单条标已读（GitHub 只支持标已读，反悔要去网页） */
    private fun markThreadRead(pos: Int) {
        val n = notifs.getOrNull(pos) ?: return
        if (n.id.isEmpty()) {
            toast("这条通知没有 id")
            return
        }
        val token = Prefs.token(this)
        if (token.isEmpty()) return
        lifecycleScope.launch {
            val res = runCatching { withContext(Dispatchers.IO) { GhClient(token).markThreadRead(n.id) } }
            res.onSuccess {
                toast("已标已读：${n.title.take(18)}")
                notifs = notifs.map { x -> if (x.id == n.id) x.copy(unread = false) else x }
                tabs.getTabAt(1)?.text = "通知 ${notifs.count { x -> x.unread }}"
                render()
            }.onFailure { showError(it) }
        }
    }

    private fun markAllRead() {
        val token = Prefs.token(this)
        if (token.isEmpty()) return
        lifecycleScope.launch {
            val res = runCatching { withContext(Dispatchers.IO) { GhClient(token).markAllRead() } }
            res.onSuccess {
                toast("已全部标已读")
                notifs = notifs.map { n -> n.copy(unread = false) }
                tabs.getTabAt(1)?.text = "通知 0"
                render()
            }.onFailure { showError(it) }
        }
    }

    // ---------------------------------------------------------------- 渲染

    private fun render() {
        val rows: List<Row> = if (mode == 0) {
            repos.map { r ->
                Row(
                    title = r.name,
                    sub = r.full,
                    tag = buildString {
                        if (r.priv) append("private · ")
                        if (r.lang.isNotEmpty()) append(r.lang).append(" · ")
                        append("★").append(r.stars)
                    },
                )
            }
        } else {
            notifs.map { n ->
                Row(
                    title = n.title,
                    sub = "${n.repo}#${n.number} · ${n.reason}",
                    tag = if (n.unread) "未读" else "",
                )
            }
        }
        adapter.submit(rows)
        val nothing = rows.isEmpty()
        empty.visibility = if (nothing) View.VISIBLE else View.GONE
        empty.text = when {
            mode == 0 && nothing -> "这个账号没有仓库"
            mode == 1 && nothing -> "没有未读通知"
            else -> ""
        }
    }

    private fun onRowClick(pos: Int) {
        if (mode == 0) {
            val r = repos.getOrNull(pos) ?: return
            startActivity(IssueListActivity.intent(this, r.full))
        } else {
            val n = notifs.getOrNull(pos) ?: return
            if (n.repo.isEmpty() || n.number <= 0L) {
                toast("这条通知没有对应的 issue")
                return
            }
            startActivity(IssueDetailActivity.intent(this, n.repo, n.number))
        }
    }

    private fun showError(t: Throwable) {
        val msg = t.message ?: t.javaClass.simpleName
        empty.visibility = View.VISIBLE
        empty.text = "失败：$msg"
        toast(msg)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
