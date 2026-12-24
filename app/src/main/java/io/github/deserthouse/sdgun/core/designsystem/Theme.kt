package io.github.deserthouse.sdgun.core.designsystem
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.Shapes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * SDGun 社区客户端 — Material 3 Expressive 设计系统
 *
 * 色彩：Android 12+ 默认跟随 Material You 动态取色；
 *      关闭时回退品牌色板——从官方资产实证取样（2026-09-30）：触屏版头栏红 #E24444 系、
 *      官方 App 启动页深红（遮罩校正后 ≈#B00000 系）、深色基因 #111111。
 * 形状：M3 的五档（8 / 12 / 16 / 20 / 28 dp，卡片用 12）；按位置定的形状（连组、图片格、小图）与角色见 [SdShape]，
 *      动效规格见 [SdMotion]（批 V2，审查报告 §三十四）。
 * 网页层：同一组色值经 [io.github.deserthouse.sdgun.web.ThemeInjector.variableCss] 注入触屏版，
 *        原生与内容共用一套设计令牌。
 */

private val SdRed = Color(0xFFB01F28)
private val SdRedDim = Color(0xFF93000A)
private val SdRedBright = Color(0xFFFFB4AB)
private val SdRedContainer = Color(0xFFFFDAD6)

private val LightColors = lightColorScheme(
    primary = SdRed,
    onPrimary = Color.White,
    primaryContainer = SdRedContainer,
    onPrimaryContainer = Color(0xFF410002),
    secondary = Color(0xFF775652),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDAD5),
    onSecondaryContainer = Color(0xFF2C1512),
    tertiary = Color(0xFF705C2E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDFA9),
    onTertiaryContainer = Color(0xFF271A00),
    background = Color(0xFFFFF8F7),
    onBackground = Color(0xFF201A19),
    surface = Color(0xFFFFF8F7),
    onSurface = Color(0xFF201A19),
    surfaceVariant = Color(0xFFF5DDDA),
    onSurfaceVariant = Color(0xFF534341),
    outline = Color(0xFF857370),
    outlineVariant = Color(0xFFD8C2BF),
    // C5：container 五档补齐（暖红阶梯）——Card 等容器不再落 baseline 灰紫，
    // 与 surface 拉开层次（浅色下"卡片发灰/层次弱"的根因）
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFEF1EE),
    surfaceContainer = Color(0xFFFCEAE6),
    surfaceContainerHigh = Color(0xFFF6E4E1),
    surfaceContainerHighest = Color(0xFFF1DED9),
)

private val DarkColors = darkColorScheme(
    primary = SdRedBright,
    onPrimary = Color(0xFF690005),
    primaryContainer = SdRedDim,
    onPrimaryContainer = SdRedContainer,
    secondary = Color(0xFFE7BDB7),
    onSecondary = Color(0xFF442926),
    secondaryContainer = Color(0xFF5D3F3B),
    onSecondaryContainer = Color(0xFFFFDAD5),
    tertiary = Color(0xFFE0C38D),
    onTertiary = Color(0xFF3F2E04),
    tertiaryContainer = Color(0xFF574419),
    onTertiaryContainer = Color(0xFFFFDFA9),
    // 官方 App 的 #111111 深色基因（对齐 + 微量暖调）
    background = Color(0xFF141112),
    onBackground = Color(0xFFEDE0DE),
    surface = Color(0xFF141112),
    onSurface = Color(0xFFEDE0DE),
    surfaceVariant = Color(0xFF534341),
    onSurfaceVariant = Color(0xFFD8C2BF),
    outline = Color(0xFFA08C8A),
    outlineVariant = Color(0xFF534341),
    // C5：深色五档（#111 基因上的暖色微阶梯）
    surfaceContainerLowest = Color(0xFF0F0D0E),
    surfaceContainerLow = Color(0xFF1B191A),
    surfaceContainer = Color(0xFF201D1E),
    surfaceContainerHigh = Color(0xFF2B2829),
    surfaceContainerHighest = Color(0xFF363333),
)

/** M3 的五档形状（卡片用 small = 12 dp）。连组、图片格、小图这些角色在 [SdShape]；动效规格在 [SdMotion] */

/** B1-9：正文排版微调（行高放宽/标题加重）——M3E 排版层级从默认抬一档 */
private val SdTypography = Typography(
    titleLarge = Typography().titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = Typography().titleMedium.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = Typography().bodyLarge.copy(lineHeight = 24.sp, letterSpacing = 0.2.sp),
    bodyMedium = Typography().bodyMedium.copy(lineHeight = 20.sp),
)

val SdShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun SDGunTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = SdShapes,
        typography = SdTypography,
        content = content,
    )
}

// ── U4 补真实现（A-R3）：原生阅读字号 ──────────────────────────────
// 正文级 typography 缩放（100~140%），与 WebView textZoom 分列两设置项；
// v1.11.0 曾纯声明发布本功能，勘误后于 v2.0.0 兑现（WidthTierTest 同批回归锁）。

/**
 * 一档文字样式按阅读字号放大（纯函数，JVM 可测）。批 V1-b（审查报告 §二十八.4 第 9 条）：行高跟着同比放大——
 * 此前只放大字号，140% 时正文是 22.4 / 24，汉字、英文、表情混排会挤在一起。没写行高的样式不替它补，照旧交给字体自己的行距。
 */
internal fun scaledForReading(style: androidx.compose.ui.text.TextStyle, f: Float): androidx.compose.ui.text.TextStyle =
    style.copy(
        fontSize = style.fontSize * f,
        lineHeight = if (style.lineHeight.isSpecified) style.lineHeight * f else style.lineHeight,
    )

/** 阅读字号下的整套排版（纯函数，JVM 可测）：正文三档与两档标题跟着放大，其余不动。[fontScalePct] 夹在 100 ~ 140 */
internal fun readingTypography(base: Typography, fontScalePct: Int): Typography {
    val f = (fontScalePct.coerceIn(100, 140)) / 100f
    return base.copy(
        bodyLarge = scaledForReading(base.bodyLarge, f),
        bodyMedium = scaledForReading(base.bodyMedium, f),
        bodySmall = scaledForReading(base.bodySmall, f),
        titleMedium = scaledForReading(base.titleMedium, f),
        titleSmall = scaledForReading(base.titleSmall, f),
    )
}

@Composable
fun ReadingTheme(fontScalePct: Int, content: @Composable () -> Unit) {
    MaterialTheme(typography = readingTypography(MaterialTheme.typography, fontScalePct)) { content() }
}

/**
 * 字号里 M3 没有档位的几处（批 V2，审查报告 §三十四 34.2 表 3）。从 `MaterialTheme.typography` 的同一族派生——
 * 跟着字体与阅读字号走，不是另起一套。
 */
val Typography.groupTitle: androidx.compose.ui.text.TextStyle
    @Composable get() = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
/** 分组标题：18 / 24 半粗（原 titleMedium 16 / 24）。用法 `MaterialTheme.typography.groupTitle` */
