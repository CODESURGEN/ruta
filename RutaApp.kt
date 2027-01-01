package dev.codesurgen.ruta

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RutaApp : Application() {
    override fun onCreate() {
        installCrashHandler(this)
        super.onCreate()
    }

    companion object {
        @Volatile
        private var installed = false

        fun installCrashHandler(context: Context) {
            if (installed) return
            installed = true
            val app = context.applicationContext
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, ex ->
                writeCrashLog(app, thread.name, ex)
                prev?.uncaughtException(thread, ex)
            }
        }

        fun writeCrashLog(context: Context, threadName: String, ex: Throwable) {
            val sw = StringWriter()
            ex.printStackTrace(PrintWriter(sw))
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val report = buildString {
                append("Ruta Crash Report\n")
                append("Time: ").append(ts).append('\n')
                append("SDK: ").append(Build.VERSION.SDK_INT).append(" (").append(Build.VERSION.RELEASE).append(")\n")
                append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
                append("Thread: ").append(threadName).append("\n\n")
                append(sw.toString())
            }
            runCatching { DiagLog.append("CRASH [$threadName]: ${sw.toString().take(2000)}") }
            runCatching { File(context.filesDir, "last_crash.txt").writeText(report) }
            runCatching {
                context.getExternalFilesDir(null)?.let { dir ->
                    File(dir, "ruta-crash.txt").writeText(report)
                }
            }
            runCatching {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "ruta-crash-${System.currentTimeMillis()}.txt")
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(report.toByteArray(Charsets.UTF_8))
                    }
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
            }
        }
    }
}
