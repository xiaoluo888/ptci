package com.qingji.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object C {
    val paper = Color(0xFFFAF9F6)
    val surface = Color(0xFFFFFFFF)
    val ink = Color(0xFF1A1917)
    val ink2 = Color(0xFF6B665D)
    val ink3 = Color(0xFFA6A199)
    val line = Color(0xFFECE8E0)
    val lineSoft = Color(0xFFF4F1EA)
    val accent = Color(0xFF2F6A54)
    val accentSoft = Color(0xFFE6F0EA)
    val income = Color(0xFF2F7A5B)
    val warn = Color(0xFFC0573F)
}

private fun cat(c: Long) = Color(c.toInt())

val categoryPalette: Map<String, Color> = mapOf(
    "餐饮" to cat(0xFFC97B5A),
    "交通" to cat(0xFF5B8FA8),
    "购物" to cat(0xFFB0889E),
    "日用" to cat(0xFF8A9A6B),
    "娱乐" to cat(0xFFC9A24B),
    "医疗" to cat(0xFF7E9E8E),
    "居住" to cat(0xFF7A7FA6),
    "通讯" to cat(0xFFA08C7A),
    "教育" to cat(0xFF6E8B9E),
    "人情" to cat(0xFFC77B7B),
    "其他" to cat(0xFFB4B0A6),
    // 收入分类：整体偏冷绿，和支出的暖色调区分开（取值与上面互不重复）
    "工资" to cat(0xFF3F7D64),
    "奖金" to cat(0xFF4A7FA8),
    "报销" to cat(0xFF8087B0),
    "退款" to cat(0xFF96A86B),
    "红包" to cat(0xFFC0573F),
    "转账" to cat(0xFF4E8C9E),
    "投资" to cat(0xFFB98A3F)
)

fun categoryColor(name: String): Color = categoryPalette[name] ?: categoryPalette["其他"]!!

val tabular = TextStyle(
    fontFamily = FontFamily.Default,
    fontFeatureSettings = "tnum"
)

private val scheme = lightColorScheme(
    primary = C.accent,
    onPrimary = Color.White,
    background = C.paper,
    onBackground = C.ink,
    surface = C.surface,
    onSurface = C.ink,
    surfaceVariant = C.lineSoft,
    onSurfaceVariant = C.ink2,
    outline = C.line,
    outlineVariant = C.lineSoft
)

private val typo = Typography(
    displayLarge = TextStyle(fontSize = 40.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1).sp),
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.5).sp),
    titleLarge = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Normal)
)

@Composable
fun JijiTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_EXPRESSION")
    isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = scheme,
        typography = typo,
        content = content
    )
}
