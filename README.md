# zfly-hub 安卓端（Kotlin + Material）

桌面端（Zig + zfly + D3D11）的同一份探明结论搬到手机上：端点、请求头、分页参数、
写权限边界全部照抄 [`docs/已探明事实.md`](docs/已探明事实.md)，不重新猜 API。

## 形态

手机窄屏放不下桌面端那套三栏常驻，改成三层导航：

1. **首页**（`MainActivity`）：`仓库` / `通知` 两个 Tab，列表行沿用桌面端的信息分层
   （标题 + 副标题 `owner/name` 或 `repo#编号 · 原因` + 右侧小标签）；Tab 上带未读数（`通知 23`）；
2. **issue 列表**（`IssueListActivity`）：`全部 / Open / Closed` 三态过滤，`per_page=30`
   触底加载下一页（和桌面端「多拉一些」同一套判据）；
3. **详情**（`IssueDetailActivity`）：正文（GFM 子集自己渲染，见 `md/Md.kt`）+ 评论分页 +
   三枚动作（复制链接 / 浏览器打开 / 关闭·重开）+ 底部评论输入框。

行视图 `ui/RowAdapter.kt`：点按＝打开，**长按通知行＝单条标已读**（仓库行长按无动作）。

## 已经能用的功能

- [x] token 手填（只存应用私有 SharedPreferences），`GET /user` 验活
- [x] 仓库列表（`per_page=100`，私有/ 语言 / ★ 全在行里）
- [x] issue/PR 列表：三态过滤 + 分页 + PR 标记 + closed 文案
- [x] 详情正文：标题 / 列表 / 引用 / 代码块 / 表格 / 行内强调（自写渲染器，不引第三方 Markdown 库）
- [x] 评论：分页显示 + 发评论（`POST …/comments`）
- [x] 关闭 / 重开 issue（`PATCH …/issues/{n}`；别人仓库 403 会明说）
- [x] 通知：未读列表 + Tab 未读数 + 全部标已读 + 点一条直接跳详情 + **长按单条标已读**
- [x] 复制链接、浏览器打开
- [x] 无窗自检入口（`--es run …`，见下）

## 还没做（写明白，不留错觉）

- [ ] device flow 登录（首版用 PAT 手填；OAuth App 要用户自己在 GitHub 上建，勾 Device Flow）
- [ ] token 用 Android Keystore 加密（现在是应用私有目录的明文 SharedPreferences）
- [ ] 图片 / 附件预览、代码高亮、正文里的链接可点
- [ ] 搜索、watch/star 等其余写操作
- [ ] 触屏手势本身（打字、长按、弹窗输入）没有自动化验证——只能人工点，见「未验证项」

## 构建

本机没有 Android SDK，**一律由 CI 出包**（和 smallDou 同一套环境）：

```bash
# 本机只做静态检查（需要 SDK 35），正常不用跑
gradle :app:assembleDebug
```

CI：`.github/workflows/android.yml`，Gradle 8.9 + AGP 8.7.3 + Kotlin 2.0.21 + JDK 17（`gradle/actions/setup-gradle@v3`，
不需要 wrapper 进仓），产物 `app/build/outputs/apk/debug/app-debug.apk`，同时挂到 `apk-latest` release 给直链。

### 只在小号跑

`if: github.repository_owner == 'study2alien'`：大号没有 Actions 额度（实测 6 秒即失败）。
做法是把本目录当**独立仓库**推到小号的 `zfly-hub-android`（子树镜像），那边根目录就是这个
`android/`：

```powershell
# 在 zfly-hub 仓库根目录执行：推大号 + 镜像小号 + 打印两边 sha
powershell -NoProfile -File scripts\mirror-android.ps1
git subtree push --prefix=android ci main       # 只镜像时的手写等价命令
```

`ci` 远端：`git@github.com:study2alien/zfly-hub-android.git`，密钥用 `D:/keys/study2alien/github_key_alt`
（本机 shell 在 SYSTEM 下，`GIT_SSH_COMMAND` 必须带 `-o IdentitiesOnly=yes`，否则会认证成另一个账号）。

固定签名：`app/zflyhub-debug.p12`（alias `doubaocat`，密码 `android`），故意入库——
CI 每次新 runner 会生成新 debug key，签名一变 `adb install -r` 就报
`INSTALL_FAILED_UPDATE_INCOMPATIBLE`。和 smallDou 共用同一把证书但 applicationId 不同，可以共存。

## 无窗自检（手机全程息屏）

**纪律**：任何情况不亮屏——`adb` / `push` / `dumpsys` / `logcat` / CI 全在息屏下做；禁 `KEYCODE_WAKEUP`、
`wm dismiss-keyguard`、`svc power stayon`；被外部点亮立即 `KEYCODE_SLEEP` 并核 `mWakefulness=Dozing`。
所以「界面对不对」不能看，只能让 App 自己走一遍、把真实数字写进 `files/report*.txt` 再取回。

一条龙脚本（等 CI → 取最新 artifact → `adb install -r` → 起入口 → 打印报告）：

```powershell
powershell -NoProfile -File scripts\android-selftest.ps1 -Step read      # 已有包时加 -NoInstall
```

| 入口 | 报告文件 | 覆盖 |
|---|---|---|
| `--es run read` | `report.txt` | 9 条读：`/user`、`/user/repos`、issues `all`/`open`、detail、comments p1/p2、notifications、`Md.render` 固定样本 |
| `--es run write` | `report.txt` | 读 9 + 写 4：发评论、关、重开、通知全部已读、单条已读、`threads/0→404`（**会真写**，要个靶子 issue） |
| `--es run ui` | `report.txt` | 首页装饰树 dump：每个 View 的宽高/文字/色值，RecyclerView 的 `items`/`children` |
| `--es run views` | `report.txt` | `item_row` / `item_comment` / 详情页整页 inflate + 真数据 bind + `measure/layout`，报真实尺寸与色值 |
| `--es run nav` | `report-nav.txt` / `report-list.txt` / `report-detail.txt` | 首页点行 → 列表 → 详情 三级真跳转，每级自己写一份 |
| `--es run notif` | `report-notif.txt` + `report-detail.txt` | 切通知 Tab → dump 前三条（标题/repo#号/原因/unread）→ 点首条进详情 |
| `--es check filter` | `report-filter.txt` | 三态过滤：all → closed → open → all 的条数与首条状态 |
| `--es check paging` | `report-paging.txt` | 触底翻页：30 → 60 → 90 增量与去重（仓库要 >30 条 issue） |

要点与坑（都是实测踩出来的）：

- `filter` / `paging` 走 `MainActivity` 转发（`-e check …`）：`IssueListActivity` 不导出，adb 直接起会被
  `Permission Denial: not exported` 拒掉。
- `nav` / `notif` 的"自检开关"用进程内标志 `SelfTest.navMode`，不是 Intent extra——子页面收不到父页面的 extra。
- **首页 RecyclerView `items=N` 但 `children=0` 是常态**：熄屏不绘制就不 bind，行视图只能靠 `views` 离屏自检，别当缺陷。
- `btnMore` 平时 `0x0` 是 GONE，不是排版坏；把它手动 `VISIBLE` 再量一次才说明问题。
- Doze 会掐网：首跑 3 条 `UnknownHostException`，`cmd deviceidle whitelist +com.luckyme258.zflyhub` 后复测全过（复测一次失败不算缺陷）。
- 取包别走 release 直链（截断 / `curl exit 52` / aria2 TLS 失败都遇到过）：走 Actions artifact zip + `tar.exe -xf`。

## 未验证项（写明白）

- 真机手打评论、token 弹窗点击输入、长按标已读的实际触屏手势——需要人工点，按纪律没有亮屏操作。
- `check filter` / `check paging`：代码与 CI 都通了，**还没在真机跑过**（下一轮第一件）。

## 目录

```
android/
├── app/src/main/java/com/luckyme258/zflyhub/
│   ├── data/GitHub.kt        # 端点、请求头、解析、写操作（照抄桌面端）
│   ├── md/Md.kt              # GFM 子集渲染器（照抄 src/md.zig 的判定规则）
│   ├── ui/RowAdapter.kt      # 列表行（点按打开 / 长按单条标已读）
│   ├── App.kt / Prefs.kt     # 强制深色 / 私有 SharedPreferences 存 token
│   ├── MainActivity.kt       # 仓库 / 通知 + 自检入口（run/ui/nav/notif/check 转发）
│   ├── IssueListActivity.kt  # 过滤 + 分页 + check filter|paging
│   ├── IssueDetailActivity.kt# 正文 + 评论 + 写操作 + nav 报告
│   └── SelfTest.kt           # 无窗自检主体（read/write/views + save）
├── docs/已探明事实.md         # 端点/语义坑/度量/验证记录（桌面+安卓双实测）
└── .github/workflows/android.yml
```
