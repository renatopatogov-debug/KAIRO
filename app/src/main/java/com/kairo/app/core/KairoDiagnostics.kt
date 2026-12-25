package com.kairo.app.core

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Buffer circular local de diagnóstico e registro de crash sem qualquer telemetria externa.
 * Remove automaticamente cookies/tokens e chaves de URL antes de armazenar.
 */
object KairoDiagnosticLog {
    private const val MAX_ENTRIES = 120
    /** Parâmetros de URL com segredo: `?key=`, `&access_token=`, `?sig=`… */
    private val SENSITIVE_PARAM_REGEX = Regex(
        """([?&](?:[a-z0-9_.-]*(?:token|secret|password)|key|auth|sap?isid|cookie|sig|signature|lsig|pot|n)=)([^&\s"']+)""",
        RegexOption.IGNORE_CASE,
    )
    /** Cabeçalho `Cookie`/`Set-Cookie`: o resto da linha inteiro é segredo (vários pares com `;`). */
    private val COOKIE_HEADER_REGEX = Regex(
        """\b((?:Set-)?Cookie)\s*[:=]\s*[^\r\n"']+""",
        RegexOption.IGNORE_CASE,
    )
    /** `Authorization` com ou sem esquema (`Bearer x`, `SAPISIDHASH x`): o segredo vem depois do nome do esquema. */
    private val AUTHORIZATION_REGEX = Regex(
        """\b(Authorization)\s*[:=]\s*(?:(?:Bearer|Basic|Token|SAPISID[0-9A-Z]*HASH)\s+)?[^\s;,"']+""",
        RegexOption.IGNORE_CASE,
    )
    private val BARE_SCHEME_REGEX = Regex(
        """\b(Bearer|SAPISID[0-9A-Z]*HASH)\s+[A-Za-z0-9._~+/=-]{8,}""",
        RegexOption.IGNORE_CASE,
    )
    private val COOKIE_VALUE_REGEX = Regex(
        """\b((?:__Secure-)?(?:[13]P)?(?:S?APISID|SID)(?:TS|CC)?|HSID|SSID|LOGIN_INFO)\s*[=:]\s*([^\s;,"']+)""",
        RegexOption.IGNORE_CASE,
    )
    /** Campos de JSON: `"access_token":"…"`, `"password":"…"`. */
    private val JSON_FIELD_REGEX = Regex(
        """"([a-z0-9_-]*(?:token|secret|password|senha)|authorization|cookie|api_?key|key)"\s*:\s*"(?:\\.|[^"\\])*"""",
        RegexOption.IGNORE_CASE,
    )
    /** `token=…` solto, fora de uma URL. */
    private val LOOSE_ASSIGNMENT_REGEX = Regex(
        """\b(access_token|refresh_token|id_token|token|password|senha)\s*=\s*([^\s&;,"']+)""",
        RegexOption.IGNORE_CASE,
    )

    private val lock = Any()
    private val entries = ArrayDeque<String>(MAX_ENTRIES)

    fun redactSecrets(raw: String): String {
        var sanitized = SENSITIVE_PARAM_REGEX.replace(raw, "$1[REDACTED]")
        sanitized = JSON_FIELD_REGEX.replace(sanitized, "\"$1\":\"[REDACTED]\"")
        sanitized = COOKIE_HEADER_REGEX.replace(sanitized, "$1=[REDACTED]")
        sanitized = AUTHORIZATION_REGEX.replace(sanitized, "$1=[REDACTED]")
        sanitized = BARE_SCHEME_REGEX.replace(sanitized, "$1 [REDACTED]")
        sanitized = COOKIE_VALUE_REGEX.replace(sanitized, "$1=[REDACTED]")
        sanitized = LOOSE_ASSIGNMENT_REGEX.replace(sanitized, "$1=[REDACTED]")
        return sanitized
    }

    fun hostSummary(url: String): String {
        val noScheme = url.substringAfter("://", url)
        val host = noScheme.substringBefore('/').substringBefore('?')
        val path = noScheme.substringAfter('/', "").substringBefore('?')
            .take(48)
        return if (path.isNotBlank()) "$host/$path" else host
    }

    fun record(tag: String, message: String, throwable: Throwable? = null, nowMs: Long = System.currentTimeMillis()) {
        val timeStr = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(nowMs))
        val errSuffix = throwable?.let { t ->
            val cls = t::class.simpleName ?: "Error"
            val msg = t.message?.take(140)?.let(::redactSecrets).orEmpty()
            if (msg.isNotBlank()) " · $cls: $msg" else " · $cls"
        }.orEmpty()
        val line = "[$timeStr][$tag] ${redactSecrets(message.trim())}$errSuffix"
        synchronized(lock) {
            if (entries.size >= MAX_ENTRIES) entries.removeFirst()
            entries.addLast(line)
        }
    }

    fun snapshotLines(): List<String> = synchronized(lock) { entries.toList() }

    fun entryCount(): Int = synchronized(lock) { entries.size }

    fun clearMemory() {
        synchronized(lock) { entries.clear() }
    }
}

object KairoCrashReporter {
    private const val CRASH_FILE_NAME = "kairo_last_crash.txt"
    private val installed = AtomicBoolean(false)

    fun install(context: Context, versionName: String, versionCode: Int) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val report = buildString {
                    appendLine("KAIRO Crash Report")
                    appendLine("Time: $ts")
                    appendLine("Version: v$versionName ($versionCode)")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
                    appendLine("Thread: ${thread.name}")
                    appendLine("---")
                    appendLine(KairoDiagnosticLog.redactSecrets(sw.toString()).take(6000))
                }
                File(appContext.filesDir, CRASH_FILE_NAME).writeText(report, Charsets.UTF_8)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun hasSavedCrash(context: Context): Boolean {
        val f = File(context.filesDir, CRASH_FILE_NAME)
        return f.exists() && f.length() > 0L
    }

    fun readSavedCrash(context: Context): String? {
        val f = File(context.filesDir, CRASH_FILE_NAME)
        if (!f.exists()) return null
        return runCatching { f.readText(Charsets.UTF_8).takeIf { it.isNotBlank() } }.getOrNull()
    }

    fun clearAll(context: Context) {
        KairoDiagnosticLog.clearMemory()
        runCatching { File(context.filesDir, CRASH_FILE_NAME).delete() }
    }

    fun buildFullReport(context: Context, versionName: String, versionCode: Int): String {
        val events = KairoDiagnosticLog.snapshotLines()
        val crash = readSavedCrash(context)
        return buildString {
            appendLine("=== KAIRO Diagnóstico Local ===")
            appendLine("Versão: v$versionName ($versionCode)")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Eventos em memória: ${events.size}")
            appendLine()
            if (!crash.isNullOrBlank()) {
                appendLine("=== Último Crash Registrado ===")
                appendLine(crash.trim())
                appendLine()
            }
            appendLine("=== Log Recente ===")
            if (events.isEmpty()) {
                appendLine("(nenhum evento registrado nesta sessão)")
            } else {
                events.forEach { appendLine(it) }
            }
        }
    }
}
