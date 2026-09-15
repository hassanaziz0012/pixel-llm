package com.example.litertserver

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File

object ModelScanner {

    fun isModelCompatible(file: File): Boolean {
        val name = file.name
        // Tensor G5 NPU models are incompatible with Tensor G4 (Pixel 9) and cause native abort
        val isTensorG5 = name.contains("Tensor_G5", ignoreCase = true) || name.contains("G5", ignoreCase = true) && name.contains("Tensor", ignoreCase = true)
        val deviceIsG5 = (Build.SOC_MODEL.contains("G5", ignoreCase = true) || Build.BOARD.contains("G5", ignoreCase = true))
        if (isTensorG5 && !deviceIsG5) {
            return false
        }
        return true
    }

    fun scanAvailableModels(context: Context? = null): List<ModelItem> {
        val results = mutableListOf<ModelItem>()
        val searchedPaths = mutableSetOf<String>()

        val candidateRoots = mutableListOf(
            File(Environment.getExternalStorageDirectory(), "Models"),
            File("/sdcard/Models"),
            File("/sdcard/Android/data/com.google.ai.edge.gallery/files"),
            File(Environment.getExternalStorageDirectory(), "Download"),
            Environment.getExternalStorageDirectory()
        )

        context?.getExternalFilesDir(null)?.let { candidateRoots.add(it) }

        for (root in candidateRoots) {
            if (root.exists() && root.canRead()) {
                scanDirectoryRecursively(root, results, searchedPaths, maxDepth = 4)
            }
        }

        // Sort so that compatible Gemma models appear first
        return results.sortedWith(
            compareByDescending<ModelItem> { isModelCompatible(File(it.path)) }
                .thenByDescending { it.name.contains("gemma", ignoreCase = true) }
                .thenByDescending { it.sizeBytes }
        )
    }

    private fun scanDirectoryRecursively(
        dir: File,
        results: MutableList<ModelItem>,
        searchedPaths: MutableSet<String>,
        maxDepth: Int
    ) {
        if (maxDepth < 0 || !dir.exists() || !dir.isDirectory) return

        val files = dir.listFiles() ?: return
        for (file in files) {
            if (file.isDirectory) {
                // Avoid scanning large unrelated directories
                val name = file.name
                if (name == "Android" && dir.absolutePath == Environment.getExternalStorageDirectory().absolutePath) {
                    // Dive into Android/data/com.google.ai.edge.gallery specifically
                    val edgeGalleryDir = File(file, "data/com.google.ai.edge.gallery/files")
                    if (edgeGalleryDir.exists()) {
                        scanDirectoryRecursively(edgeGalleryDir, results, searchedPaths, maxDepth = 3)
                    }
                    continue
                }
                if (name.startsWith(".") || name == "DCIM" || name == "Pictures" || name == "Movies") {
                    continue
                }
                scanDirectoryRecursively(file, results, searchedPaths, maxDepth - 1)
            } else {
                val fileName = file.name
                val isModel = fileName.endsWith(".litertlm", ignoreCase = true) ||
                        (fileName.endsWith(".bin", ignoreCase = true) && !fileName.contains("cache")) ||
                        fileName.endsWith(".task", ignoreCase = true)

                if (isModel && searchedPaths.add(file.absolutePath)) {
                    val readableName = parseModelName(file)
                    results.add(
                        ModelItem(
                            id = file.nameWithoutExtension,
                            name = readableName,
                            path = file.absolutePath,
                            sizeBytes = file.length(),
                            isAvailable = file.canRead() && isModelCompatible(file)
                        )
                    )
                }
            }
        }
    }

    private fun parseModelName(file: File): String {
        val name = file.name
        val parentName = file.parentFile?.name ?: ""
        val grandParentName = file.parentFile?.parentFile?.name ?: ""

        val baseName = when {
            name.contains("gemma-4-E4B", ignoreCase = true) || grandParentName.contains("Gemma_4_E4B", ignoreCase = true) ->
                "Gemma 4 E4B IT (${formatSize(file.length())})"
            name.contains("gemma-4-E2B", ignoreCase = true) || grandParentName.contains("Gemma_4_E2B", ignoreCase = true) ->
                "Gemma 4 E2B IT (${formatSize(file.length())})"
            name.contains("gemma-3-1b", ignoreCase = true) ->
                "Gemma 3 1B IT (${formatSize(file.length())})"
            name.contains("gemma-2-2b", ignoreCase = true) ->
                "Gemma 2 2B IT (${formatSize(file.length())})"
            else -> "${file.name} (${formatSize(file.length())})"
        }

        return if (!isModelCompatible(file)) {
            "$baseName [Incompatible SoC]"
        } else {
            baseName
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt()
        val formatted = String.format(
            "%.2f %s",
            bytes / Math.pow(1024.0, digitGroups.toDouble()),
            units[digitGroups]
        )
        return formatted
    }
}
