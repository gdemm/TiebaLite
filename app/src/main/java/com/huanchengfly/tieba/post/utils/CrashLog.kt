package com.huanchengfly.tieba.post.utils

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 全局崩溃落盘：只存时间/版本/异常栈，不含账号凭据。设置-关于里可查看。 */
object CrashLog {
    private const val FILE_NAME = "last_crash.log"

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                    .format(Date())
                File(appContext.filesDir, FILE_NAME).writeText(
                    "时间: $time\n线程: ${thread.name}\n$sw"
                )
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun read(context: Context): String? = try {
        File(context.filesDir, FILE_NAME).takeIf { it.exists() }?.readText()
    } catch (_: Throwable) {
        null
    }
}
