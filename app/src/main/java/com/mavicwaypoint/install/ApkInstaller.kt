package com.mavicwaypoint.install

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

sealed interface ApkInstallLaunchResult {
    data object Launched : ApkInstallLaunchResult
    data object NeedsUnknownSourcesPermission : ApkInstallLaunchResult
    data class Error(val message: String) : ApkInstallLaunchResult
}

object ApkInstaller {
    fun launchInstall(
        context: Context,
        apkFile: File,
        openSettingsIfBlocked: Boolean = true
    ): ApkInstallLaunchResult {
        val externalCacheDir = context.externalCacheDir
            ?: return ApkInstallLaunchResult.Error("External cache directory is unavailable.")
        val apkExists = try {
            apkFile.exists() && apkFile.isFile
        } catch (error: SecurityException) {
            return ApkInstallLaunchResult.Error(error.message ?: "Cannot access APK file.")
        }
        if (!apkExists) {
            return ApkInstallLaunchResult.Error("APK file not found: ${apkFile.absolutePath}")
        }

        val canonicalDir: File
        val canonicalApk: File
        try {
            canonicalDir = File(externalCacheDir, "apk").canonicalFile
            canonicalApk = apkFile.canonicalFile
        } catch (error: IOException) {
            return ApkInstallLaunchResult.Error(error.message ?: "Cannot resolve APK file path.")
        } catch (error: SecurityException) {
            return ApkInstallLaunchResult.Error(error.message ?: "Cannot access APK file path.")
        }

        if (!canonicalApk.path.startsWith(canonicalDir.path + File.separator)) {
            return ApkInstallLaunchResult.Error(
                "APK must reside inside externalCacheDir/apk for FileProvider."
            )
        }

        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            if (openSettingsIfBlocked) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(settingsIntent)
                } catch (error: ActivityNotFoundException) {
                    return ApkInstallLaunchResult.Error(
                        error.message ?: "Cannot open unknown-app install settings."
                    )
                } catch (error: SecurityException) {
                    return ApkInstallLaunchResult.Error(
                        error.message ?: "Cannot open unknown-app install settings."
                    )
                }
            }
            return ApkInstallLaunchResult.NeedsUnknownSourcesPermission
        }

        val apkUri = try {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                canonicalApk
            )
        } catch (error: IllegalArgumentException) {
            return ApkInstallLaunchResult.Error(error.message ?: "Cannot create APK content URI.")
        } catch (error: SecurityException) {
            return ApkInstallLaunchResult.Error(error.message ?: "Cannot access APK content URI.")
        }
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(installIntent)
            ApkInstallLaunchResult.Launched
        } catch (error: ActivityNotFoundException) {
            ApkInstallLaunchResult.Error(error.message ?: "No package installer is available.")
        } catch (error: SecurityException) {
            ApkInstallLaunchResult.Error(error.message ?: "Package installer launch was denied.")
        }
    }
}
