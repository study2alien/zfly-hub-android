package com.luckyme258.zflyhub.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * GitHub REST 薄封装：端点、请求头、分页参数全部照抄桌面端已经验过的那一套
 * （见 docs/已探明事实.md），一个字符都不重新猜。
 *
 * 只在 Dispatchers.IO 上调；所有方法要么返回结果，要么抛 [GhException]。
 */
class GhException(val code: Int, msg: String) : Exception(msg)

data class Repo(
    val full: String,
    val name: String,
    val priv: Boolean,
    val stars: Int,
    val lang: String,
    val updated: String,
)

data class Issue(
    val number: Long,
    val title: String,
    val state: String,
    val isPr: Boolean,
    val comments: Int,
    val author: String,
)

data class IssueDetail(
    val number: Long,
    val title: String,
    val state: String,
    val isPr: Boolean,
    val comments: Int,
    val author: String,
    val body: String,
)

data class Comment(val author: String, val body: String, val createdAt: String)

data class Notif(
    val id: String,
    val repo: String,
    val number: Long,
    val title: String,
    val reason: String,
    val unread: Boolean,
)

class GhClient(private val token: String) {

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    // ---------------------------------------------------------------- 传输

    private fun call(path: String, method: String = "GET", json: String? = null): String {
        val url = if (path.startsWith("http")) path else API + path
        val b = Request.Builder()
            .url(url)
            // 桌面端实测就发这三条；写请求再多一条 Content-Type（下面 body 非空时带上）
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "zfly-hub-android")
            .header("Authorization", "Bearer $token")
        if (json != null) {
            b.method(method, json.toRequestBody(JSON))
        } else {
            b.method(method, null)
        }
        http.newCall(b.build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw GhException(r.code, hint(r.code))
            return body
        }
    }

    private fun hint(code: Int): String = when (code) {
        401 -> "token 无效或已过期（401）"
        403 -> "没权限或额度用完（403）"
        404 -> "仓库 / issue 不存在，或 token 看不到它（404）"
        422 -> "请求体被拒（422）"
        else -> "HTTP $code"
    }

    // ---------------------------------------------------------------- 读

    /** `GET /user`：验证 token 是否可用，顺便拿登录名 */
    fun me(): String = JSONObject(call("/user")).optString("login")

    /** `GET /user/repos?sort=updated`：per_page 上限就是 100 */
    fun repos(perPage: Int = 100, page: Int = 1): List<Repo> {
        val a = JSONArray(call("/user/repos?sort=updated&per_page=$perPage&page=$page"))
        val out = ArrayList<Repo>(a.length())
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            out.add(
                Repo(
                    full = o.optString("full_name"),
                    name = o.optString("name"),
                    priv = o.optBoolean("private"),
                    stars = o.optInt("stargazers_count"),
                    lang = if (o.isNull("language")) "" else o.optString("language"),
                    updated = o.optString("updated_at"),
                )
            )
        }
        return out
    }

    /** `GET /repos/{o}/{r}/issues?state=all|open|closed`：PR 混在里面，靠 `pull_request` 区分 */
    fun issues(repo: String, state: String = "all", perPage: Int = 30, page: Int = 1): List<Issue> {
        val a = JSONArray(call("/repos/$repo/issues?state=$state&per_page=$perPage&page=$page"))
        val out = ArrayList<Issue>(a.length())
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            out.add(
                Issue(
                    number = o.optLong("number"),
                    title = o.optString("title"),
                    state = o.optString("state"),
                    isPr = o.has("pull_request"),
                    comments = o.optInt("comments"),
                    author = o.optJSONObject("user")?.optString("login").orEmpty(),
                )
            )
        }
        return out
    }

    fun detail(repo: String, number: Long): IssueDetail {
        val o = JSONObject(call("/repos/$repo/issues/$number"))
        return IssueDetail(
            number = o.optLong("number"),
            title = o.optString("title"),
            state = o.optString("state"),
            isPr = o.has("pull_request"),
            comments = o.optInt("comments"),
            author = o.optJSONObject("user")?.optString("login").orEmpty(),
            body = o.optString("body"),
        )
    }

    /** `GET /repos/{o}/{r}/issues/{n}/comments?per_page=30&page=N` */
    fun comments(repo: String, number: Long, perPage: Int = 30, page: Int = 1): List<Comment> {
        val a = JSONArray(call("/repos/$repo/issues/$number/comments?per_page=$perPage&page=$page"))
        val out = ArrayList<Comment>(a.length())
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            out.add(
                Comment(
                    author = o.optJSONObject("user")?.optString("login").orEmpty(),
                    body = o.optString("body"),
                    createdAt = o.optString("created_at"),
                )
            )
        }
        return out
    }

    /** `GET /notifications?all=false`：`repo` scope 的 token 实测就能拉（不用 notifications scope） */
    fun notifications(perPage: Int = 50, page: Int = 1): List<Notif> {
        val a = JSONArray(call("/notifications?all=false&per_page=$perPage&page=$page"))
        val out = ArrayList<Notif>(a.length())
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val subject = o.optJSONObject("subject") ?: continue
            val url = subject.optString("url")
            val repo = repoFromSubject(url)
            if (repo.isEmpty()) continue // 通知里也有非 issue 的类型，列表里先不显示
            out.add(
                Notif(
                    id = o.optString("id"),
                    repo = repo,
                    number = numberFromSubject(url),
                    title = subject.optString("title"),
                    reason = o.optString("reason"),
                    unread = o.optBoolean("unread", true),
                )
            )
        }
        return out
    }

    // ---------------------------------------------------------------- 写

    /** `POST /repos/{o}/{r}/issues/{n}/comments`：body 用 JSONObject 转义，别手拼 */
    fun postComment(repo: String, number: Long, text: String) {
        val json = JSONObject().put("body", text).toString()
        call("/repos/$repo/issues/$number/comments", "POST", json)
    }

    /** `PATCH /repos/{o}/{r}/issues/{n}`：关 / 重开。别人的仓库会 403 */
    fun setState(repo: String, number: Long, state: String) {
        call("/repos/$repo/issues/$number", "PATCH", "{\"state\":\"$state\"}")
    }

    /** `PUT /notifications`：全部标已读 */
    fun markAllRead() {
        call("/notifications", "PUT", "{\"read\":true}")
    }

    /** `PUT /notifications/threads/{id}`（桌面端用的是 PATCH，两者都收） */
    fun markThreadRead(id: String) {
        call("/notifications/threads/$id", "PATCH", "{}")
    }

    companion object {
        const val API = "https://api.github.com"
        private val JSON = "application/json".toMediaType()

        /** `https://api.github.com/repos/o/r/issues/12` → `o/r` */
        fun repoFromSubject(url: String): String {
            val mark = "/repos/"
            val i = url.indexOf(mark)
            if (i < 0) return ""
            val rest = url.substring(i + mark.length)
            val j = rest.indexOf('/')
            if (j < 0) return ""
            val afterOwner = rest.substring(j + 1)
            val k = afterOwner.indexOf('/')
            return if (k < 0) rest else rest.substring(0, j + 1 + k)
        }

        /** `…/issues/12` 或 `…/pulls/12` → 12 */
        fun numberFromSubject(url: String): Long {
            val j = url.lastIndexOf('/')
            if (j < 0) return 0
            return url.substring(j + 1).toLongOrNull() ?: 0
        }
    }
}
