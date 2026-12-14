package com.qingji.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.qingji.app.util.TimeUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** 回到前台重新校准账单日，页面一直开着也在本地午夜刷新。 */
@Composable
internal fun rememberLedgerDay(): Long {
    val owner = LocalLifecycleOwner.current
    return produceState(TimeUtil.startOfDay(System.currentTimeMillis()), owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                val now = System.currentTimeMillis()
                value = TimeUtil.startOfDay(now)
                delay((TimeUtil.endOfDay(now) - now).coerceAtLeast(1L))
            }
        }
    }.value
}
