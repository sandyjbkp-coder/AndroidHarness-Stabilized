package com.androidharness.app.tools.python

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream

object AssetExtractor {
    private const val TAG = "AssetExtractor"
    private const val ASSET_ROOT = "python-agent"
    private const val VERSION_FILE = ".extracted_version"
    private const val VERSION = "1"

    fun extractIfNeeded(context: Context): Boolean {
        val target = File(context.filesDir, "agent")
        val versionFile = File(target, VERSION_FILE)
        if (target.exists() && versionFile.exists() && versionFile.readText().trim() == VERSION) {
            return true
        }
        return try {
            target.mkdirs()
            copyAssetDir(context, ASSET_ROOT, target)
            versionFile.writeText(VERSION)
            true
        } catch (e: Exception) {
            Log.e(TAG, "extraction failed", e)
            false
        }
    }

    /**
     * Recursively copies an asset directory (or file) to [target].
     *
     * AssetManager.list() returns an empty array both for leaf files and for
     * empty directories, so we cannot distinguish them by list alone. We try
     * to open the path as a file first; if it throws FileNotFoundException it
     * is an (possibly empty) directory and we just ensure the target exists.
     * Asset entry names are sanitized to block path traversal (e.g. "..").
     */
    private fun copyAssetDir(context: Context, assetPath: String, target: File) {
        val assets = context.assets.list(assetPath) ?: emptyArray()
        if (assets.isEmpty()) {
            // Might be a leaf file or an empty directory. Try opening as a file.
            try {
                context.assets.open(assetPath).use { input ->
                    FileOutputStream(target).use { out -> input.copyTo(out) }
                }
            } catch (e: FileNotFoundException) {
                // Empty directory — ensure the target dir exists.
                Log.d(TAG, "Empty asset directory, creating: $assetPath")
                target.mkdirs()
            }
            return
        }
        target.mkdirs()
        for (name in assets) {
            if (!isSafeAssetName(name)) {
                Log.w(TAG, "Skipping unsafe asset name: $name")
                continue
            }
            copyAssetDir(context, "$assetPath/$name", File(target, name))
        }
    }

    /** Rejects names that could escape the target directory (e.g. "..", absolute paths). */
    private fun isSafeAssetName(name: String): Boolean {
        return name.isNotEmpty() &&
            name != "." &&
            name != ".." &&
            !name.contains("/") &&
            !name.contains("\\") &&
            !name.startsWith(File.separator)
    }
}
