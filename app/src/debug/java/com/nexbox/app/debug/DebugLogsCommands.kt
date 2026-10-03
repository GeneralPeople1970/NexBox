package com.nexbox.app.debug

import android.content.Context
import com.nexbox.app.util.NexLog
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal class DebugLogsCommands(private val context: Context) {
    fun logsGet(): JSONObject {
        val settings = NexLog.settings.value
        val entries = NexLog.snapshot()
        val levelCounts = JSONObject()
        NexLog.Level.entries.forEach { level ->
            levelCounts.put(level.name, entries.count { it.level == level })
        }
        val levels = JSONArray().apply {
            NexLog.Level.entries.forEach { level ->
                put(JSONObject().put("name", level.name).put("label", level.label).put("priority", level.priority))
            }
        }
        return JSONObject()
            .put("recordingEnabled", settings.recordingEnabled)
            .put("adbEnabled", settings.adbEnabled)
            .put("debugEnabled", settings.recordingEnabled && settings.adbEnabled)
            .put("cliEnabled", settings.recordingEnabled && settings.adbEnabled)
            .put("captureEnabled", settings.recordingEnabled || settings.adbEnabled)
            .put("entryCount", entries.size)
            .put("maxEntries", 3000)
            .put("levelCounts", levelCounts)
            .put("levels", levels)
            .put("storageError", NexLog.storageError.value ?: JSONObject.NULL)
            .put("oldestTimeMillis", entries.minOfOrNull { it.timeMillis } ?: JSONObject.NULL)
            .put("newestTimeMillis", entries.maxOfOrNull { it.timeMillis } ?: JSONObject.NULL)
    }

    fun logsSet(payload: JSONObject): JSONObject {
        val combinedKey = when {
            payload.has("debugEnabled") -> "debugEnabled"
            payload.has("cliEnabled") -> "cliEnabled"
            else -> null
        }
        if (combinedKey != null) {
            val requested = payload.getBoolean(combinedKey)
            check(NexLog.setDebugEnabled(requested) &&
                NexLog.settings.value.recordingEnabled == requested &&
                NexLog.settings.value.adbEnabled == requested) { "Could not update debug logging setting" }
        }
        if (payload.has("recordingEnabled")) {
            val requested = payload.getBoolean("recordingEnabled")
            check(NexLog.setRecordingEnabled(requested) &&
                NexLog.settings.value.recordingEnabled == requested) { "Could not update recording setting" }
        }
        if (payload.has("adbEnabled")) {
            val requested = payload.getBoolean("adbEnabled")
            check(NexLog.setAdbEnabled(requested) &&
                NexLog.settings.value.adbEnabled == requested) { "Could not update adb logging setting" }
        }
        return logsGet()
    }

    fun logsClear(): JSONObject {
        val before = NexLog.snapshot().size
        NexLog.i("DebugCLI", "action=clear-logs entries=$before")
        check(NexLog.clear()) { "Could not clear diagnostic logs" }
        return logsGet()
            .put("clearedEntries", before)
            .put("clearScheduled", true)
    }

    fun logsList(payload: JSONObject): JSONObject {
        val all = NexLog.snapshot()
        val filtered = filterLogEntries(all, payload)
        val limit = logLimit(payload)
        val selected = if (payload.optBoolean("newestFirst", true)) {
            filtered.sortedWith(compareByDescending<NexLog.Entry> { it.timeMillis }.thenByDescending { it.id })
        } else {
            filtered.sortedWith(compareBy<NexLog.Entry> { it.timeMillis }.thenBy { it.id })
        }.take(limit)
        return JSONObject()
            .put("totalCount", all.size)
            .put("matchedCount", filtered.size)
            .put("returnedCount", selected.size)
            .put("minLevel", payload.optString("minLevel").takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("level", payload.optString("level").takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("query", payload.optString("query").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("tag", payload.optString("tag").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("userId", if (payload.has("userId")) payload.getInt("userId") else JSONObject.NULL)
            .put("createTime", if (payload.has("createTime")) payload.getLong("createTime") else JSONObject.NULL)
            .put("packageName", payload.optString("packageName").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("process", payload.optString("process").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("thread", payload.optString("thread").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("session", payload.optString("session").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("context", payload.optString("context").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("entries", JSONArray().apply { selected.forEach { put(logEntryJson(it)) } })
    }

    fun logsHistory(payload: JSONObject): JSONObject {
        val minimum = payload.optString("minLevel").trim().takeIf { it.isNotEmpty() }?.let(::parseLogLevelFilter)
        val exact = payload.optString("level").trim().takeIf { it.isNotEmpty() }?.let(::parseLogLevelFilter)
        val queryTerms = payload.optString("query").trim().take(160).split(Regex("\\s+"))
            .filter { it.isNotEmpty() }.take(12)
        val tag = payload.optString("tag").trim().takeIf { it.isNotEmpty() }
        val requestedLimit = payload.optInt("limit", 1000)
        require(requestedLimit in 1..10000) { "limit must be between 1 and 10000" }
        val limit = requestedLimit
        val history = NexLog.historyForDebug()
        val lines = JSONArray()
        var matched = 0
        outer@ for (file in history) {
            val fileLines = file.text.lines()
            for (index in fileLines.indices) {
                val line = fileLines[index]
                if (line.isBlank()) continue
                val level = NexLog.Level.entries.firstOrNull { line.contains(" ${it.label}/") }
                if (minimum != null && (level == null || level.priority < minimum.priority)) continue
                if (exact != null && level != exact) continue
                if (tag != null && !line.contains("/$tag:", true) && !line.contains(" $tag/", true)) continue
                if (!queryTerms.all { term -> line.contains(term, true) }) continue
                matched++
                if (lines.length() < limit) {
                    lines.put(JSONObject().put("file", file.name).put("line", index + 1).put("text", line))
                }
                if (lines.length() >= limit && payload.optBoolean("stopAtLimit", false)) break@outer
            }
        }
        return JSONObject().put("matchedCount", matched).put("returnedCount", lines.length())
            .put("files", history.size).put("entries", lines)
    }

    fun logsExport(payload: JSONObject): JSONObject {
        val diagnostics = payload.optBoolean("diagnostics", false)
        val snapshot = NexLog.snapshot()
        val filtered = if (diagnostics) emptyList() else filterLogEntries(snapshot, payload)
        val uri = if (diagnostics) NexLog.exportDiagnosticsForShare()
        else NexLog.exportForShare(filtered, "CLI filtered logs")
        check(uri != null) { "Log export is unavailable" }
        val directory = requireNotNull(context.getExternalFilesDir(DebugCommandProvider.DEBUG_DIRECTORY)) {
            "External app storage is unavailable for log export"
        }
        check(directory.isDirectory || directory.mkdirs()) { "Could not create debug export directory" }
        directory.listFiles().orEmpty().filter {
            it.isFile && it.name.startsWith("logs-export-") &&
                System.currentTimeMillis() - it.lastModified() > 24 * 60 * 60 * 1000L
        }.forEach { it.delete() }
        val extension = if (diagnostics) ".zip" else ".txt"
        val output = File.createTempFile("logs-export-", extension, directory)
        try {
            val input = context.contentResolver.openInputStream(uri)
            checkNotNull(input) { "Could not read generated log export" }.use { stream ->
                output.outputStream().use { out -> stream.copyTo(out) }
            }
        } catch (failure: Throwable) {
            output.delete()
            throw failure
        }
        return JSONObject()
            .put("kind", if (diagnostics) "diagnostics" else "snapshot")
            .put("path", output.absolutePath)
            .put("fileName", output.name)
            .put("sizeBytes", output.length())
            .put("diagnostics", diagnostics)
            .put("matchedCount", if (diagnostics) JSONObject.NULL else filtered.size)
    }

    private fun filterLogEntries(entries: List<NexLog.Entry>, payload: JSONObject): List<NexLog.Entry> {
        val minimum = payload.optString("minLevel").trim().takeIf { it.isNotEmpty() }?.let(::parseLogLevelFilter)
        val exact = payload.optString("level").trim().takeIf { it.isNotEmpty() }?.let(::parseLogLevelFilter)
        val queryTerms = payload.optString("query").trim().take(160).split(Regex("\\s+"))
            .filter { it.isNotEmpty() }.take(12)
        val tag = payload.optString("tag").trim().takeIf { it.isNotEmpty() }
        val process = payload.optString("process").trim().takeIf { it.isNotEmpty() }
        val thread = payload.optString("thread").trim().takeIf { it.isNotEmpty() }
        val session = payload.optString("session").trim().takeIf { it.isNotEmpty() }
        val context = payload.optString("context").trim().takeIf { it.isNotEmpty() }
        val packageName = payload.optString("packageName").trim().takeIf { it.isNotEmpty() }
        val userId = if (payload.has("userId")) payload.getInt("userId") else null
        val userContext = userId?.let { Regex("(?:^|\\s)userId=${Regex.escape(it.toString())}(?:\\s|$)") }
        val createTime = if (payload.has("createTime")) payload.getLong("createTime") else null
        val generationContext = createTime?.let { Regex("(?:^|\\s)generation=${Regex.escape(it.toString())}(?:\\s|$)") }
        val since = if (payload.has("sinceMillis")) payload.getLong("sinceMillis") else null
        val until = if (payload.has("untilMillis")) payload.getLong("untilMillis") else null
        require(since == null || until == null || since <= until) { "sinceMillis must be <= untilMillis" }
        return entries.filter { entry ->
            (minimum == null || entry.level.priority >= minimum.priority) &&
                (exact == null || entry.level == exact) &&
                (tag == null || entry.tag.contains(tag, ignoreCase = true)) &&
                (process == null || entry.origin?.process?.contains(process, true) == true) &&
                (thread == null || entry.origin?.thread?.contains(thread, true) == true) &&
                (session == null || entry.origin?.session?.contains(session, true) == true) &&
                (context == null || entry.origin?.context?.contains(context, true) == true) &&
                (packageName == null || entry.message.contains(packageName, true) ||
                    entry.origin?.context?.contains(packageName, true) == true) &&
                matchesRegex(userContext, entry.origin?.context) &&
                matchesRegex(generationContext, entry.origin?.context) &&
                (since == null || entry.timeMillis >= since) &&
                (until == null || entry.timeMillis <= until) &&
                queryTerms.all { term ->
                    entry.tag.contains(term, true) || entry.message.contains(term, true) ||
                        entry.origin?.let { origin ->
                            origin.process.contains(term, true) || origin.thread.contains(term, true) ||
                                origin.session.contains(term, true) || origin.context.contains(term, true)
                        } == true
                }
        }
    }

    private fun logLimit(payload: JSONObject): Int {
        val limit = payload.optInt("limit", 300)
        require(limit in 1..3000) { "limit must be between 1 and 3000" }
        return limit
    }

    private fun matchesRegex(regex: Regex?, value: String?): Boolean =
        regex == null || (value != null && regex.containsMatchIn(value))

    private fun parseLogLevel(value: String): NexLog.Level = NexLog.Level.entries.firstOrNull {
        it.name.equals(value, ignoreCase = true) || it.label.equals(value, ignoreCase = true)
    } ?: error("Unknown log level: $value")

    private fun parseLogLevelFilter(value: String): NexLog.Level? = when {
        value.equals("all", ignoreCase = true) || value.equals("none", ignoreCase = true) -> null
        else -> parseLogLevel(value)
    }

    private fun logEntryJson(entry: NexLog.Entry): JSONObject = JSONObject()
        .put("id", entry.id)
        .put("timeMillis", entry.timeMillis)
        .put("level", entry.level.name)
        .put("priority", entry.level.priority)
        .put("tag", entry.tag)
        .put("message", entry.message)
        .put("origin", entry.origin?.let {
            JSONObject().put("timeMillis", it.timeMillis).put("process", it.process).put("pid", it.pid)
                .put("thread", it.thread).put("session", it.session).put("context", it.context)
        } ?: JSONObject.NULL)
}
