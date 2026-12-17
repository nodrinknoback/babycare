package com.zero.common.util

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.blankj.utilcode.util.LogUtils
import java.util.UUID

/** 启动标识只在后台读一次；计时热路径只读取系统时钟与内存缓存。 */
object TimerClock {
    private val processId = UUID.randomUUID().toString()
    @Volatile private var bootCount: Int? = null
    @Volatile private var initialized = false

    fun initialize(context: Context) {
        check(Looper.myLooper() != Looper.getMainLooper())
        bootCount = try {
            Settings.Global.getInt(context.applicationContext.contentResolver, Settings.Global.BOOT_COUNT)
                .takeIf { it >= 0 }
        } catch (_: Exception) {
            LogUtils.w("启动时钟标识读取失败，跨进程计时使用兼容恢复")
            null
        }
        // 读完再置位：并发的后台入口看到已初始化时，启动标识一定已经就位。
        initialized = true
    }

    /**
     * 后台入口（计时通知按钮、开机补发）可能在进程刚启动、App 的异步读取还没完成时就要用时钟：
     * 这时就地读一次启动标识，不然同一次开机里的计时会被当成跨了重启，暂停就打上待核对标记。
     */
    fun ensureInitialized(context: Context) {
        if (!initialized) initialize(context)
    }

    fun snapshot(): TimerClockSnapshot = TimerClockSnapshot(
        wallTimeMs = System.currentTimeMillis(),
        elapsedRealtimeMs = SystemClock.elapsedRealtime(),
        bootCount = bootCount,
        processId = processId
    )
}
