# android/ — notes for coding agents

这是 `zfly-hub` 的安卓端子树；镜像后它就是这个仓库（`study2alien/zfly-hub-android`）的根。
通用纪律见主仓 [`../AGENTS.md`](../AGENTS.md)，这里只写安卓端特有的。

## 本机不编译

没有 Android SDK。改完只做静态修改就提交，**出包一律 CI**。要装到机上就从 CI 取
（release 直链不稳，走 artifact zip + `tar.exe -xf`，脚本已封装）：

```powershell
powershell -NoProfile -File ..\scripts\android-selftest.ps1 -Step read          # 含等 CI / 下载 / 安装
powershell -NoProfile -File ..\scripts\android-selftest.ps1 -Step read -NoInstall  # 只重跑
```

## 真机全程息屏

禁亮屏命令（`KEYCODE_WAKEUP` / `dismiss-keyguard` / `svc power stayon`）；验证只能走
`--es run <step>` + `files/report*.txt`。入口语义、报告文件名、判读常识见
[`README.md`](README.md)「无窗自检」。

## 自检入口的两个结构性约束（不是偶发）

- `nav` / `notif` 的开关是进程内标志 `SelfTest.navMode`：Intent extra 只给到 `MainActivity`，
  子 Activity 收不到父页面的 extra。
- `check filter|paging` 必须由 `MainActivity` 转发（`-e check …`）：`IssueListActivity` 没导出，
  adb 直接起会被 `Permission Denial: not exported` 拒。

## CI 只在镜像仓跑

workflow 里 `if: github.repository_owner == 'study2alien'`；大号私有仓没有 Actions 额度。
推送用主仓 `scripts/mirror-android.ps1`（推大号 + 子树镜像 + 核对两边 sha），别手推到镜像仓。

## 签名

`app/zflyhub-debug.p12` 故意入库（alias `doubaocat` / 密码 `android`）：CI 每次新 runner 换 key
会让 `adb install -r` 报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。别删、别改密码。
