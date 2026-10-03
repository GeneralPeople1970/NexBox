package com.nexbox.app.debug

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Base64
import com.nexbox.app.data.RuntimeSettingsSaveException
import com.nexbox.app.util.NexLog
import com.nexbox.core.utils.ConfigurationStopException
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Debug-only adb control plane. Release builds do not merge this source set. */
class DebugCommandProvider : ContentProvider() {
    private lateinit var router: DebugCommandRouter

    override fun onCreate(): Boolean {
        val appContext = requireNotNull(context)
        // ContentProviders are created before Application.onCreate on a cold start. Make the
        // diagnostic surface self-contained so `logs enable/clear` is usable during boot failures.
        NexLog.install(appContext)
        router = DebugCommandRouter(appContext)
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        var command = ""
        if (method != METHOD_EXECUTE) return response(command, false, null,
            IllegalArgumentException("Unsupported debug provider method"))
        if (!isAllowedCaller()) return response(command, false, null,
            SecurityException("Debug commands require adb shell, root, or the app UID"))
        val callingIdentity = Binder.clearCallingIdentity()
        return try {
            val wire = readPayload(arg, extras)
            command = wire.optString("command").trim()
            val payload = wire.optJSONObject("request") ?: JSONObject()
            val result = router.execute(command, payload)
            val batchFailed = result.optInt("failureCount", 0) > 0
            response(command, !batchFailed, result,
                if (batchFailed) java.io.IOException("Some items failed; see data.failures") else null)
        } catch (failure: Throwable) {
            NexLog.e("DebugCLI", "command=$command stage=failed", failure)
            val saved = if (failure is ConfigurationStopException) {
                val targets = JSONArray().apply {
                    failure.failedTargets.forEach { target ->
                        put(JSONObject().put("packageName", target.packageName).put("userId", target.userId)
                            .put("createTime", target.generation))
                    }
                }
                JSONObject().put("configurationSaved", true).put("retryCommand", "config.retry-stops")
                    .put("failedTargets", targets).put("retryRequest", JSONObject().put("targets", targets))
            } else if (failure is RuntimeSettingsSaveException) {
                if (failure.unconfirmedKeys.isEmpty()) {
                    JSONObject().put("configurationSaved", false).put("previousConfigurationRestored", true)
                } else {
                    JSONObject().put("configurationSaved", JSONObject.NULL).put("partialSavePossible", true)
                        .put("unconfirmedKeys", JSONArray(failure.unconfirmedKeys.toList()))
                }
            } else null
            response(command, false, saved, failure)
        } finally {
            Binder.restoreCallingIdentity(callingIdentity)
        }
    }

    private fun isAllowedCaller(): Boolean {
        val uid = Binder.getCallingUid()
        return uid == Process.myUid() || uid == SHELL_UID || uid == ROOT_UID
    }

    private fun readPayload(arg: String?, extras: Bundle?): JSONObject {
        val encodedArg = arg?.trim().orEmpty()
        val path = if (encodedArg.startsWith("file:")) encodedArg.removePrefix("file:").trim()
            else extras?.getString(EXTRA_PAYLOAD_PATH)?.trim().orEmpty()
        if (path.isNotEmpty()) {
            val file = File(path).canonicalFile
            val root = requireNotNull(context).getExternalFilesDir(DEBUG_DIRECTORY)?.canonicalFile
                ?: File(requireNotNull(context).filesDir, DEBUG_DIRECTORY).canonicalFile
            require(file.path.startsWith(root.path + File.separator)) { "Payload path is outside the debug directory" }
            require(file.isFile && file.length() <= MAX_PAYLOAD_BYTES) { "Invalid or oversized payload file" }
            return try {
                JSONObject(file.readText(Charsets.UTF_8))
            } finally {
                file.delete()
            }
        }
        val encoded = if (encodedArg.startsWith("b64:")) encodedArg.removePrefix("b64:").trim()
            else extras?.getString(EXTRA_PAYLOAD_B64)?.trim().orEmpty()
        if (encoded.isEmpty()) return JSONObject().put("command", encodedArg)
        val bytes = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        require(bytes.size <= MAX_PAYLOAD_BYTES) { "Payload is too large" }
        return JSONObject(bytes.toString(Charsets.UTF_8))
    }

    private fun response(command: String, ok: Boolean, data: JSONObject?, failure: Throwable?): Bundle {
        val envelope = JSONObject()
            .put("schema", 1)
            .put("ok", ok)
            .put("command", command)
            .put("requestId", UUID.randomUUID().toString())
        if (data != null || ok) envelope.put("data", data ?: JSONObject())
        if (!ok) envelope.put("error", JSONObject()
            .put("code", errorCode(failure))
            .put("message", failure?.message?.take(512) ?: "Debug command failed"))
        val json = envelope.toString()
        val bytes = json.toByteArray(Charsets.UTF_8)
        return Bundle().apply {
            putBoolean("ok", ok)
            if (bytes.size <= MAX_INLINE_RESPONSE_BYTES) {
                putString("json_b64", Base64.encodeToString(bytes,
                    Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
            } else {
                val directory = requireNotNull(context).getExternalFilesDir(DEBUG_DIRECTORY)
                    ?: error("External app storage is unavailable for a large response")
                check(directory.isDirectory || directory.mkdirs()) { "Could not create response directory" }
                directory.listFiles().orEmpty().filter {
                    it.isFile && it.name.startsWith("response-") &&
                        System.currentTimeMillis() - it.lastModified() > RESPONSE_RETENTION_MS
                }.forEach { it.delete() }
                val output = File.createTempFile("response-", ".json", directory)
                FileOutputStream(output).use { it.write(bytes) }
                putString("json_path", output.absolutePath)
            }
        }
    }

    private fun errorCode(failure: Throwable?): String = when (failure) {
        is ConfigurationStopException -> "config_saved_stop_failed"
        is RuntimeSettingsSaveException -> "runtime_settings_save_failed"
        is SecurityException -> "permission_denied"
        is IllegalArgumentException -> "invalid_request"
        is IllegalStateException -> "state_unavailable"
        else -> "command_failed"
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        const val METHOD_EXECUTE = "execute"
        const val EXTRA_PAYLOAD_B64 = "payload_b64"
        const val EXTRA_PAYLOAD_PATH = "payload_path"
        const val DEBUG_DIRECTORY = "debug-cli"
        private const val MAX_PAYLOAD_BYTES = 512 * 1024L
        private const val MAX_INLINE_RESPONSE_BYTES = 48 * 1024
        private const val RESPONSE_RETENTION_MS = 10 * 60 * 1000L
        private const val SHELL_UID = 2000
        private const val ROOT_UID = 0
    }
}
