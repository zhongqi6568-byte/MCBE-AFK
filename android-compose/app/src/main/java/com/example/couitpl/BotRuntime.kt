package com.example.couitpl

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf

/**
 * 挂机场景的全局运行时状态。三块分开记：
 * - AppVisibility：窗口在不在前台（决定要不要停掉 UI 侧的 GPU 工作）
 * - MemoryState：系统给的内存压力等级（onTrimMemory 分级的落点）
 * - BotState：挂机服务自己的心跳状态（给界面看，也给服务写）
 */

object AppVisibility {
    /** true = 至少有一个 Activity 处于 STARTED（窗口可见） */
    val visible = mutableStateOf(true)
}

object MemoryState {
    /** ComponentCallbacks2 的 TRIM_MEMORY_* 原值，0 表示没有压力 */
    val level = mutableIntStateOf(0)

    /** 系统明确说了「UI 不可见」——这是可以放心丢掉纯 UI 资源的信号 */
    val uiHidden: Boolean
        get() = level.intValue >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
}

object BotState {
    val running = mutableStateOf(false)
    val startedAt = mutableLongStateOf(0L)
    /** 已经跑了多少个心跳 */
    val ticks = mutableLongStateOf(0L)
    /** 最近一次心跳的耗时（ms），用来判断任务贵不贵 */
    val lastCostMs = mutableLongStateOf(0L)
    /** 当前生效的间隔（ms）：前台 / 后台两档 */
    val intervalMs = mutableLongStateOf(1000L)
    /** 用户设定的前台账本间隔 */
    val baseIntervalMs = mutableLongStateOf(1000L)
}
