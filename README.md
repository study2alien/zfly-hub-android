# zfly-hub 安卓端（Kotlin + Material）

桌面端（Zig + zfly + D3D11）的同一份探明结论搬到手机上：端点、请求头、分页参数、
写权限边界全部照抄 [`docs/已探明事实.md`](docs/已探明事实.md)，不重新猜 API。

## 形态

手机窄屏放不下桌面端那套三栏常驻，改成三层导航：

1. **首页**（`MainActivity`）：`仓库` / `通知` 两个 Tab，列表行沿用桌面端的信息分层
   （标题 + 副标题 `owner/name` 或 `repo#编号 · 原因` + 右侧小标签）；
2. **issue 列表**（`IssueListActivity`）：`全部 / Open / Closed` 三态过滤，`per_page=30`
   触底加载下一页（和桌面端「多拉一些」同一套判据）；
3. **详情**（`IssueDetailActivity`）：正文（GFM 子集自己渲染，见 `md/Md.kt`）+ 评论分页 +
   三枚动作（复制链接 / 浏览器打开 / 关闭·重开）+ 底部评论输入框。

## 已经能用的功能

- [x] token 手填（只存应用私有 SharedPreferences），`GET /user` 验活
- [x] 仓库列表（`per_page=100`，私有/ 语言 / ★ 全在行里）
- [x] issue/PR 列表：三态过滤 + 分页 + PR 标记 + closed 文案
- [x] 详情正文：标题 / 列表 / 引用 / 代码块 / 表格 / 行内强调（自写渲染器，不引第三方 Markdown 库）
- [x] 评论：分页显示 + 发评论（`POST …/comments`）
- [x] 关闭 / 重开 issue（`PATCH …/issues/{n}`；别人仓库 403 会明说）
- [x] 通知：未读列表 + 全部标已读 + 点一条直接跳详情
- [x] 复制链接、浏览器打开

## 还没做（写明白，不留错觉）

- [ ] device flow 登录（首版用 PAT 手填；OAuth App 要用户自己在 GitHub 上建，勾 Device Flow）
- [ ] token 用 Android Keystore 加密（现在是应用私有目录的明文 SharedPreferences）
- [ ] 通知单条标已读的界面入口（`GhClient.markThreadRead` 已实现，没接 UI）
- [ ] 图片 / 附件预览、代码高亮、跳转链接可点
- [ ] 搜索、watch/star 等其余写操作

## 构建

本地没有 Android SDK，**一律由 CI 出包**（和 smallDou 同一套环境）：

```bash
# 本地只做静态检查时
gradle :app:assembleDebug   # 需要本机有 SDK 35
```

CI：`.github/workflows/android.yml`，Gradle 8.9 + AGP 8.7.3 + Kotlin 2.0.21 + JDK 17，
产物 `app/build/outputs/apk/debug/app-debug.apk`，同时挂到 `apk-latest` release 上给直链。

### 只在小号跑

`if: github.repository_owner == 'study2alien'`：大号没有 Actions 额度（实测 6 秒即失败）。
做法是把本目录当**独立仓库**推到小号的 `zfly-hub-android`（子树镜像），那边根目录就是这个
`android/`：

```powershell
# 在 zfly-hub 仓库根目录执行（大号 origin 照常推，小号走子树）
git subtree push --prefix=android ci main
```

`ci` 远端：`git@github.com:study2alien/zfly-hub-android.git`，密钥用 `D:/keys/study2alien/github_key_alt`。

固定签名：`app/zflyhub-debug.p12`（alias `doubaocat`，密码 `android`），故意入库——
CI 每次新 runner 会生成新 debug key，签名一变 `adb install -r` 就报
`INSTALL_FAILED_UPDATE_INCOMPATIBLE`。和 smallDou 共用同一把证书但 applicationId 不同，可以共存。

## 目录

```
android/
├── app/src/main/java/com/luckyme258/zflyhub/
│   ├── data/GitHub.kt        # 端点、请求头、解析、写操作（照抄桌面端）
│   ├── md/Md.kt              # GFM 子集渲染器（照抄 src/md.zig 的判定规则）
│   ├── ui/RowAdapter.kt      # 列表行
│   ├── MainActivity.kt       # 仓库 / 通知
│   ├── IssueListActivity.kt  # 过滤 + 分页
│   ├── IssueDetailActivity.kt# 正文 + 评论 + 写操作
│   ├── App.kt / Prefs.kt
├── docs/已探明事实.md
└── .github/workflows/android.yml
```
