package io.github.deserthouse.sdgun.core.designsystem

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * 动效规则（批 V2，审查报告 §三十四 34.2 表 4）。哪种变化用哪种规格是纯函数（JVM 可测）：
 *
 * | 哪种变化 | 规格 | 系统动画关了 |
 * |---|---|---|
 * | 用户直接触发的反馈（赞的弹跳） | 带一点回弹的弹簧（[userTriggered]） | 直接切到终态 |
 * | 状态切换（横幅、FAB、页签行的收放、看图器的控件组） | 淡入淡出 + 尺寸插值，200 ms（[state]） | 直接切到终态 |
 * | 列表内容回填 | 不逐行动画 | — |
 *
 * 开关、赞、收藏不拿动画暗示服务端已确认（进行中 = 文字 + 禁点），这里不提供规格。
 */
object SdMotion {
    /** 状态切换的时长 */
    const val STATE_MS = 200

    const val BOUNCE_DAMPING = Spring.DampingRatioLowBouncy
    const val BOUNCE_STIFFNESS = Spring.StiffnessMediumLow

    /** 状态切换：淡入淡出 + 尺寸插值。[animationsEnabled] 为 false（系统动画关着）时直接切到终态 */
    fun <T> state(animationsEnabled: Boolean): FiniteAnimationSpec<T> =
        if (animationsEnabled) tween(STATE_MS) else snap()

    /** 用户直接触发的反馈：带一点回弹的弹簧。[animationsEnabled] 为 false 时直接切到终态 */
    fun <T> userTriggered(animationsEnabled: Boolean): FiniteAnimationSpec<T> = when {
        !animationsEnabled -> snap()
        else -> spring(dampingRatio = BOUNCE_DAMPING, stiffness = BOUNCE_STIFFNESS)
    }

    /** [state] 的规格是不是「带插值的那一种」（JVM 断言用：关着的时候不能是它） */
    fun isInterpolating(spec: AnimationSpec<*>): Boolean = spec is TweenSpec<*> || spec is SpringSpec<*>
}

/**
 * 系统动画开着没有（动画时长缩放不是 0）。跟着系统的设置变：用户在无障碍里关掉动画，正在看的页面直接切到终态。
 */
@Composable
fun animationsEnabled(): Boolean {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = ValueAnimator.areAnimatorsEnabled()
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        runCatching { context.contentResolver.registerContentObserver(uri, false, observer) }
        onDispose { runCatching { context.contentResolver.unregisterContentObserver(observer) } }
    }
    return enabled
}

/** 状态切换用的规格（[SdMotion.state]），按当前系统设置取 */
@Composable
fun <T> sdStateSpec(): FiniteAnimationSpec<T> = SdMotion.state(animationsEnabled())

/** 状态切换的进场：淡入 + 纵向展开 */
@Composable
fun sdStateEnter(): EnterTransition = fadeIn(sdStateSpec<Float>()) + expandVertically(sdStateSpec<androidx.compose.ui.unit.IntSize>())

/** 状态切换的退场：淡出 + 纵向收起 */
@Composable
fun sdStateExit(): ExitTransition = fadeOut(sdStateSpec<Float>()) + shrinkVertically(sdStateSpec<androidx.compose.ui.unit.IntSize>())
