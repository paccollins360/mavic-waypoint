package com.mavicwaypoint.install

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

sealed interface ApkStageResult {
    data class Ready(val apkFile: File, val sourceLabel: String, val sizeBytes: Long) : ApkStageResult
    data class Error(val message: String) : ApkStageResult
}

data class GitHubApkSourceConfig(
    val owner: String,
    val repo: String,
    val releaseAssetNamePrefix: String = "mavic-waypoint",
    val actionsArtifactName: String = "mavic-waypoint-debug-apk",
    val githubToken: String? = null
)

object GitHubApkDownloader {
    private const val MAX_DOWNLOAD_BYTES = 512L * 1024 * 1024
    private const val MAX_EXPANDED_ARTIFACT_BYTES = 768L * 1024 * 1024
    private const val MAX_API_RESPONSE_BYTES = 5L * 1024 * 1024
    private const val MAX_REDIRECTS = 5

    suspend fun checkAndStageLatestApk(
        context: Context,
        config: GitHubApkSourceConfig,
        outputFileName: String = "mavic-waypoint.apk"
    ): ApkStageResult = withContext(Dispatchers.IO) {
        val externalCacheDir = context.externalCacheDir
            ?: return@withContext ApkStageResult.Error("External cache directory is unavailable.")
        if (
            outputFileName.isBlank() ||
            File(outputFileName).name != outputFileName ||
            !outputFileName.endsWith(".apk", ignoreCase = true)
        ) {
            return@withContext ApkStageResult.Error("Output filename must be a simple .apk filename.")
        }

        val stageDir = File(externalCacheDir, "apk")
        try {
            if ((!stageDir.exists() && !stageDir.mkdirs()) || !stageDir.isDirectory) {
                return@withContext ApkStageResult.Error("Unable to create APK staging directory.")
            }
        } catch (error: SecurityException) {
            return@withContext ApkStageResult.Error(error.message ?: "Cannot access APK staging directory.")
        }

        val targetFile = File(stageDir, outputFileName)
        var tempApk: File? = null
        var tempZip: File? = null
        try {
            require(config.owner.matches(Regex("[A-Za-z0-9_.-]+"))) { "Invalid GitHub owner." }
            require(config.repo.matches(Regex("[A-Za-z0-9_.-]+"))) { "Invalid GitHub repository." }
            val stagedApk = File.createTempFile("mavic-apk-", ".part", stageDir)
            tempApk = stagedApk

            val releaseAsset = fetchLatestReleaseApkAsset(config)
            if (releaseAsset != null) {
                downloadToFile(releaseAsset.downloadUrl, stagedApk, config.githubToken, false)
                validateApk(stagedApk)
                promoteTempFile(stagedApk, targetFile)
                return@withContext ApkStageResult.Ready(
                    targetFile,
                    "Release: ${releaseAsset.tagName} / ${releaseAsset.name}",
                    targetFile.length()
                )
            }

            val artifact = fetchLatestActionsArtifact(config)
                ?: return@withContext ApkStageResult.Error(
                    "No release APK or matching Actions artifact found."
                )
            val stagedZip = File.createTempFile("mavic-artifact-", ".zip.part", stageDir)
            tempZip = stagedZip
            downloadToFile(artifact.archiveDownloadUrl, stagedZip, config.githubToken, true)
            if (!extractFirstApkFromZip(stagedZip, stagedApk)) {
                return@withContext ApkStageResult.Error(
                    "Artifact '${artifact.name}' did not contain a valid APK."
                )
            }
            validateApk(stagedApk)
            promoteTempFile(stagedApk, targetFile)
            ApkStageResult.Ready(
                targetFile,
                "Actions #${artifact.runId}: ${artifact.name}",
                targetFile.length()
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: IOException) {
            ApkStageResult.Error(error.message ?: "APK download or staging failed.")
        } catch (error: JSONException) {
            ApkStageResult.Error(error.message ?: "GitHub returned invalid JSON.")
        } catch (error: IllegalArgumentException) {
            ApkStageResult.Error(error.message ?: "Invalid GitHub APK configuration.")
        } catch (error: IllegalStateException) {
            ApkStageResult.Error(error.message ?: "GitHub APK download failed.")
        } catch (error: SecurityException) {
            ApkStageResult.Error(error.message ?: "APK staging was denied.")
        } finally {
            tempZip?.delete()
            tempApk?.delete()
        }
    }

    private data class ReleaseAssetInfo(val tagName: String, val name: String, val downloadUrl: String)
    private data class ArtifactInfo(val runId: Long, val name: String, val archiveDownloadUrl: String)

    private fun fetchLatestReleaseApkAsset(config: GitHubApkSourceConfig): ReleaseAssetInfo? {
        val baseUrl = "https://api.github.com/repos/${config.owner}/${config.repo}"
        val body = httpGetJson("$baseUrl/releases/latest", config.githubToken) ?: return null
        val release = JSONObject(body)
        val tagName = release.optString("tag_name", "latest")
        val assets = release.optJSONArray("assets") ?: return null
        var fallback: ReleaseAssetInfo? = null
        for (index in 0 until assets.length()) {
            val asset = assets.getJSONObject(index)
            val name = asset.optString("name")
            val downloadUrl = asset.optString("browser_download_url")
            if (name.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
                val info = ReleaseAssetInfo(tagName, name, downloadUrl)
                if (name.startsWith(config.releaseAssetNamePrefix, ignoreCase = true)) return info
                if (fallback == null) fallback = info
            }
        }
        return fallback
    }

    private fun fetchLatestActionsArtifact(config: GitHubApkSourceConfig): ArtifactInfo? {
        val url =
            "https://api.github.com/repos/${config.owner}/${config.repo}/actions/artifacts?per_page=30"
        val body = httpGetJson(url, config.githubToken) ?: return null
        val artifacts = JSONObject(body).optJSONArray("artifacts") ?: JSONArray()
        for (index in 0 until artifacts.length()) {
            val item = artifacts.getJSONObject(index)
            val name = item.optString("name")
            val downloadUrl = item.optString("archive_download_url")
            if (!item.optBoolean("expired", false) &&
                name == config.actionsArtifactName &&
                downloadUrl.isNotBlank()
            ) {
                val runId = item.optJSONObject("workflow_run")?.optLong("id", -1L) ?: -1L
                return ArtifactInfo(runId, name, downloadUrl)
            }
        }
        return null
    }

    private fun httpGetJson(urlString: String, token: String?): String? {
        val url = URL(urlString)
        if (!url.protocol.equals("https", ignoreCase = true) ||
            !url.host.equals("api.github.com", ignoreCase = true)
        ) {
            throw IOException("Refusing non-GitHub API URL.")
        }
        val connection = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "mavic-waypoint-android")
            if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
        }
        return try {
            when (val status = connection.responseCode) {
                in 200..299 -> readLimited(connection.inputStream, MAX_API_RESPONSE_BYTES)
                404 -> null
                else -> throw IllegalStateException("GitHub API returned HTTP $status.")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadToFile(
        urlString: String,
        destination: File,
        token: String?,
        acceptZip: Boolean
    ) {
        var currentUrl = URL(urlString)
        if (!currentUrl.protocol.equals("https", ignoreCase = true) ||
            (!currentUrl.host.equals("github.com", ignoreCase = true) &&
                !currentUrl.host.equals("api.github.com", ignoreCase = true))
        ) {
            throw IOException("Refusing download URL outside GitHub HTTPS hosts.")
        }

        var redirects = 0
        while (true) {
            if (!currentUrl.protocol.equals("https", ignoreCase = true)) {
                throw IOException("Refusing insecure download redirect.")
            }
            val connection = (currentUrl.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 60_000
                setRequestProperty(
                    "Accept",
                    if (acceptZip) "application/vnd.github+json" else "application/octet-stream"
                )
                setRequestProperty("User-Agent", "mavic-waypoint-android")
                if (
                    !token.isNullOrBlank() &&
                    (currentUrl.host.equals("api.github.com", true) ||
                        currentUrl.host.equals("github.com", true))
                ) {
                    setRequestProperty("Authorization", "Bearer $token")
                }
            }

            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("GitHub download redirect had no Location header.")
                    if (redirects >= MAX_REDIRECTS) {
                        throw IOException("GitHub download exceeded the redirect limit.")
                    }
                    currentUrl = URL(currentUrl, location)
                    redirects += 1
                    continue
                }
                if (status !in 200..299) {
                    throw IllegalStateException("GitHub download failed with HTTP $status.")
                }
                val contentLength = connection.getHeaderFieldLong("Content-Length", -1L)
                if (contentLength > MAX_DOWNLOAD_BYTES) {
                    throw IOException("GitHub download exceeds the maximum permitted size.")
                }
                writeLimited(connection.inputStream, destination, MAX_DOWNLOAD_BYTES)
                return
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun readLimited(input: java.io.InputStream, maxBytes: Long): String {
        val output = ByteArrayOutputStream()
        input.use {
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) throw IOException("GitHub API response is too large.")
                output.write(buffer, 0, count)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun writeLimited(
        input: java.io.InputStream,
        destination: File,
        maxBytes: Long
    ) {
        input.use { source ->
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > maxBytes) throw IOException("GitHub download exceeds the maximum permitted size.")
                    output.write(buffer, 0, count)
                }
            }
        }
    }

    private fun extractFirstApkFromZip(zipFile: File, outApk: File): Boolean {
        ZipInputStream(zipFile.inputStream().buffered()).use { input ->
            val buffer = ByteArray(64 * 1024)
            var expandedBytes = 0L
            var entry = input.nextEntry
            while (entry != null) {
                val isApk = !entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)
                var apkBytes = 0L
                val output = if (isApk) FileOutputStream(outApk) else null
                try {
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        expandedBytes += count
                        if (expandedBytes > MAX_EXPANDED_ARTIFACT_BYTES) {
                            throw IOException("Actions artifact exceeds the maximum expanded size.")
                        }
                        if (isApk) {
                            apkBytes += count
                            if (apkBytes > MAX_DOWNLOAD_BYTES) {
                                throw IOException("APK in Actions artifact is too large.")
                            }
                            output?.write(buffer, 0, count)
                        }
                    }
                } finally {
                    output?.close()
                }
                input.closeEntry()
                if (isApk) return apkBytes > 0L
                entry = input.nextEntry
            }
        }
        return false
    }

    private fun validateApk(apkFile: File) {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            throw IOException("Downloaded APK is empty.")
        }
        ZipFile(apkFile).use { apk ->
            if (apk.getEntry("AndroidManifest.xml") == null) {
                throw IOException("Downloaded file is not a valid APK.")
            }
        }
    }

    private fun promoteTempFile(tempFile: File, targetFile: File) {
        try {
            Os.rename(tempFile.absolutePath, targetFile.absolutePath)
        } catch (error: ErrnoException) {
            throw IOException("Unable to replace staged APK.", error)
        }
    }
}
