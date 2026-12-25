package com.luckyme258.zflyhub

import android.content.Context

/**
 * token 存在应用私有 SharedPreferences（/data/data/<pkg>/shared_prefs，别的 App 读不到）。
 * 不引第三方加密库：手机上这点体量，加密库带来的依赖风险大于收益；
 * 真要更强就等桌面端那套 DPAPI 思路在 Android 上换 Keystore 再说（已记进 README 的待办）。
 */
object Prefs {
    private const val NAME = "zflyhub"
    private const val KEY_TOKEN = "token"

    private fun sp(c: Context) = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun token(c: Context): String = sp(c).getString(KEY_TOKEN, "").orEmpty()

    fun setToken(c: Context, t: String) {
        sp(c).edit().putString(KEY_TOKEN, t.trim()).apply()
    }

    fun hasToken(c: Context): Boolean = token(c).isNotEmpty()
}
