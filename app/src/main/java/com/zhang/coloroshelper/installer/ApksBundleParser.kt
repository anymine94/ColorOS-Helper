package com.zhang.coloroshelper.installer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

data class SplitApkItem(
    val name: String,
    val file: File,
    val sizeBytes: Long,
    var selected: Boolean = true
)

data class ParsedBundle(
    val displayName: String,
    val stageDir: File,
    val items: List<SplitApkItem>,
    val appLabel: String?,
    val packageName: String?,
    val versionName: String?
)

object ApksBundleParser {

    fun parseUris(context: Context, uris: List<Uri>): ParsedBundle {
        require(uris.isNotEmpty()) { "未选择任何安装包文件" }

        val rootStage = File(context.cacheDir, "apks_stage")
        cleanupOldStages(rootStage)
        val stageDir = File(rootStage, "session_${System.currentTimeMillis()}").apply { mkdirs() }

        val items = mutableListOf<SplitApkItem>()
        val usedNames = mutableSetOf<String>()
        val displayNames = mutableListOf<String>()

        uris.forEachIndexed { uriIndex, uri ->
            val rawName = resolveDisplayName(context, uri) ?: "package_${uriIndex + 1}"
            displayNames.add(rawName)
            val safeRaw = sanitizeFileName(rawName, "package_${uriIndex + 1}")
            val tempInput = File(stageDir, "_in_${uriIndex}_$safeRaw")

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempInput).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: throw IllegalArgumentException("无法读取文件: $rawName")

            if (tempInput.length() <= 0L) {
                throw IllegalArgumentException("文件为空: $rawName")
            }

            val extracted = tryExtractApksFromZip(tempInput, stageDir, usedNames)
            if (extracted.isNotEmpty()) {
                items.addAll(extracted)
                tempInput.delete()
            } else if (isSingleApk(tempInput, rawName)) {
                val targetName = uniqueName(
                    if (safeRaw.endsWith(".apk", ignoreCase = true)) safeRaw else "$safeRaw.apk",
                    usedNames
                )
                val targetFile = File(stageDir, targetName)
                if (!tempInput.renameTo(targetFile)) {
                    tempInput.copyTo(targetFile, overwrite = true)
                    tempInput.delete()
                }
                items.add(SplitApkItem(targetName, targetFile, targetFile.length(), true))
            } else {
                tempInput.delete()
                throw IllegalArgumentException("未在文件中找到有效的 .apk 安装包: $rawName")
            }
        }

        if (items.isEmpty()) {
            throw IllegalArgumentException("未解析到任何可安装的 APK 分包")
        }

        // Put base.apk first if present, then sort remaining items by name
        val sortedItems = items.sortedWith(
            compareByDescending<SplitApkItem> { it.name.equals("base.apk", ignoreCase = true) }
                .thenBy { it.name.lowercase() }
        )

        val baseCandidate = sortedItems.firstOrNull { it.name.equals("base.apk", ignoreCase = true) }
            ?: sortedItems.maxByOrNull { it.sizeBytes }
            ?: sortedItems.first()

        var appLabel: String? = null
        var packageName: String? = null
        var versionName: String? = null
        runCatching {
            val pm = context.packageManager
            val info = pm.getPackageArchiveInfo(baseCandidate.file.absolutePath, 0)
            if (info != null) {
                packageName = info.packageName
                versionName = info.versionName
                info.applicationInfo?.let { ai ->
                    ai.sourceDir = baseCandidate.file.absolutePath
                    ai.publicSourceDir = baseCandidate.file.absolutePath
                    appLabel = ai.loadLabel(pm)?.toString()
                }
            }
        }

        val bundleTitle = if (displayNames.size == 1) {
            displayNames.first()
        } else {
            "${displayNames.first()} 等 ${displayNames.size} 个文件"
        }

        return ParsedBundle(
            displayName = bundleTitle,
            stageDir = stageDir,
            items = sortedItems,
            appLabel = appLabel,
            packageName = packageName,
            versionName = versionName
        )
    }

    private fun tryExtractApksFromZip(
        file: File,
        stageDir: File,
        usedNames: MutableSet<String>
    ): List<SplitApkItem> {
        val result = mutableListOf<SplitApkItem>()
        runCatching {
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                val apkEntries = mutableListOf<java.util.zip.ZipEntry>()
                var hasRootManifest = false
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val name = entry.name
                    if (name == "AndroidManifest.xml") {
                        hasRootManifest = true
                    }
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkEntries.add(entry)
                    }
                }
                // A normal APK has AndroidManifest.xml at root and shouldn't be unpacked as a bundle
                if (hasRootManifest && apkEntries.isEmpty()) {
                    return emptyList()
                }
                if (apkEntries.isEmpty()) {
                    return emptyList()
                }

                val canonicalStage = stageDir.canonicalPath
                for (entry in apkEntries) {
                    val baseName = File(entry.name).name
                    val safeName = uniqueName(sanitizeFileName(baseName, "split.apk"), usedNames)
                    val outFile = File(stageDir, safeName)
                    if (!outFile.canonicalPath.startsWith(canonicalStage + File.separator)) {
                        continue
                    }
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(outFile).use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                        }
                    }
                    if (outFile.length() > 0L) {
                        result.add(SplitApkItem(safeName, outFile, outFile.length(), true))
                    } else {
                        outFile.delete()
                    }
                }
            }
        }
        return result
    }

    private fun isSingleApk(file: File, rawName: String): Boolean {
        val hasManifest = runCatching {
            ZipFile(file).use { zip -> zip.getEntry("AndroidManifest.xml") != null }
        }.getOrDefault(false)
        return hasManifest || rawName.endsWith(".apk", ignoreCase = true)
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        if ("content".equals(uri.scheme, ignoreCase = true)) {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    private fun sanitizeFileName(name: String, fallback: String): String {
        val clean = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if (clean.isBlank() || clean == "." || clean == "..") fallback else clean
    }

    private fun uniqueName(candidate: String, used: MutableSet<String>): String {
        if (used.add(candidate)) return candidate
        val dot = candidate.lastIndexOf('.')
        val base = if (dot > 0) candidate.substring(0, dot) else candidate
        val ext = if (dot > 0) candidate.substring(dot) else ""
        var idx = 2
        while (true) {
            val next = "${base}_$idx$ext"
            if (used.add(next)) return next
            idx++
        }
    }

    fun cleanupOldStages(rootStage: File) {
        runCatching {
            if (!rootStage.exists()) return
            rootStage.listFiles()?.forEach { child ->
                child.deleteRecursively()
            }
        }
    }
}
