package uk.co.dbak91.fastfiles

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.WindowInsetsController

enum class ThemeMode(val key: String) {
    LIGHT("light"),
    DARK("dark"),
    SYSTEM("system");

    companion object {
        fun fromKey(k: String?): ThemeMode = entries.firstOrNull { it.key == k } ?: LIGHT
    }
}

data class Palette(
    val isDark: Boolean,
    val pageBg: Int,
    val sectionBg: Int,
    val cardBg: Int,
    val cardBorder: Int,
    val divider: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val inputBg: Int,
    val pillBg: Int,
    val accent: Int,
    val accentText: Int,
    val accentSoftBg: Int,
    val accentSoftBorder: Int,
    val accentSoftText: Int,
    val dangerSoftBg: Int,
    val dangerText: Int,
    val folderFill: Int,
    val hiddenFolderFill: Int,
    val radioBorder: Int,
    val dialogTheme: Int
)

object ThemeStore {
    private const val PREFS = "fastfiles_prefs"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_SORT = "default_sort"
    private const val KEY_HIDDEN = "default_show_hidden"

    val light = Palette(
        isDark = false,
        pageBg = Color.parseColor("#FFFFFF"),
        sectionBg = Color.parseColor("#F5F6F8"),
        cardBg = Color.parseColor("#FFFFFF"),
        cardBorder = Color.parseColor("#E8EAED"),
        divider = Color.parseColor("#F0F1F4"),
        textPrimary = Color.parseColor("#1E2022"),
        textSecondary = Color.parseColor("#8E939B"),
        inputBg = Color.parseColor("#F3F4F6"),
        pillBg = Color.parseColor("#F1F3F5"),
        accent = Color.parseColor("#3B82F6"),
        accentText = Color.WHITE,
        accentSoftBg = Color.parseColor("#EFF6FF"),
        accentSoftBorder = Color.parseColor("#BFDBFE"),
        accentSoftText = Color.parseColor("#2563EB"),
        dangerSoftBg = Color.parseColor("#FEE2E2"),
        dangerText = Color.parseColor("#DC2626"),
        folderFill = Color.parseColor("#639BFF"),
        hiddenFolderFill = Color.parseColor("#B9D1FA"),
        radioBorder = Color.parseColor("#D1D5DB"),
        dialogTheme = android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
    )

    val dark = Palette(
        isDark = true,
        pageBg = Color.parseColor("#121418"),
        sectionBg = Color.parseColor("#181B21"),
        cardBg = Color.parseColor("#1E222A"),
        cardBorder = Color.parseColor("#2B303B"),
        divider = Color.parseColor("#232730"),
        textPrimary = Color.parseColor("#F1F3F5"),
        textSecondary = Color.parseColor("#9CA3AF"),
        inputBg = Color.parseColor("#252A34"),
        pillBg = Color.parseColor("#252A34"),
        accent = Color.parseColor("#60A5FA"),
        accentText = Color.parseColor("#0B1220"),
        accentSoftBg = Color.parseColor("#1A273B"),
        accentSoftBorder = Color.parseColor("#2D4568"),
        accentSoftText = Color.parseColor("#93C5FD"),
        dangerSoftBg = Color.parseColor("#3B1C1E"),
        dangerText = Color.parseColor("#FCA5A5"),
        folderFill = Color.parseColor("#60A5FA"),
        hiddenFolderFill = Color.parseColor("#3B4D6B"),
        radioBorder = Color.parseColor("#4B5563"),
        dialogTheme = android.R.style.Theme_DeviceDefault_Dialog_Alert
    )

    fun getMode(context: Context): ThemeMode {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return ThemeMode.fromKey(prefs.getString(KEY_THEME, ThemeMode.LIGHT.key))
    }

    fun setMode(context: Context, mode: ThemeMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, mode.key)
            .apply()
    }

    fun getDefaultSort(context: Context): SortMode {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return SortMode.fromKey(prefs.getString(KEY_SORT, SortMode.NAME_ASC.key))
    }

    fun setDefaultSort(context: Context, mode: SortMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SORT, mode.key)
            .apply()
    }

    fun getDefaultShowHidden(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HIDDEN, false)

    fun setDefaultShowHidden(context: Context, show: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HIDDEN, show)
            .apply()
    }

    fun resolvePalette(context: Context): Palette {
        val mode = getMode(context)
        val isDark = when (mode) {
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
            ThemeMode.SYSTEM -> {
                val nightFlags = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                nightFlags == Configuration.UI_MODE_NIGHT_YES
            }
        }
        return if (isDark) dark else light
    }

    @Suppress("DEPRECATION")
    fun applySystemBars(activity: Activity, palette: Palette) {
        val w = activity.window ?: return
        w.statusBarColor = palette.pageBg
        w.navigationBarColor = palette.pageBg
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            val appearance = if (palette.isDark) 0 else mask
            w.insetsController?.setSystemBarsAppearance(appearance, mask)
        } else {
            var flags = w.decorView.systemUiVisibility
            flags = if (palette.isDark) {
                flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            } else {
                flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            }
            w.decorView.systemUiVisibility = flags
        }
    }
}
