package com.uit.finance.core.speech.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import com.uit.finance.core.speech.SpeechPermission
import kotlinx.coroutines.CompletableDeferred

/** Quyền `RECORD_AUDIO`, xin qua một Activity trong suốt của module (S4), cùng cách `core/notification`. */
internal class AndroidSpeechPermission(private val context: Context) : SpeechPermission {

    override suspend fun isGranted(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override suspend fun request(): Boolean {
        if (isGranted()) return true
        return SpeechPermissionBridge.run {
            context.startActivity(
                Intent(context, SpeechPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    override fun openSystemSettings() {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

class SpeechPermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_CODE)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE) {
            SpeechPermissionBridge.complete(grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED)
            finish()
        }
    }

    internal companion object { const val REQUEST_CODE = 7113 }
}

internal object SpeechPermissionBridge {
    private val lock = Any()
    private var pending: CompletableDeferred<Boolean>? = null

    suspend fun run(start: () -> Unit): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        synchronized(lock) {
            pending?.complete(false)
            pending = deferred
        }
        return try {
            start()
            deferred.await()
        } finally {
            synchronized(lock) { if (pending === deferred) pending = null }
        }
    }

    fun complete(granted: Boolean) {
        synchronized(lock) {
            pending?.complete(granted)
            pending = null
        }
    }
}
