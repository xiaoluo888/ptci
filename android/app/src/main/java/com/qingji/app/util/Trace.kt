package com.qingji.app.util

import android.content.Context
import android.util.Log

/**
 * 前台判定的过程记录。
 *
 * 只用 logcat 输出，不落文件：真机上把日志写进 files 目录会占住调用线程，
 * 判定线程和主线程都会跟着停住，悬浮球就再也不更新了。
 * 排查时用 `adb logcat -s QingJi` 看。
 */
object Trace {

    private const val TAG = "QingJi"

    fun init(@Suppress("UNUSED_PARAMETER") ctx: Context) = Unit

    fun d(msg: String) {
        Log.i(TAG, msg)
    }

    fun clear() = Unit
}
