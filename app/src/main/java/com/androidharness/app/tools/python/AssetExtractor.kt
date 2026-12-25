package com.androidharness.app.tools.python

import android.content.Context
import android.util.Log
import java.io.File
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

    private fun copyAssetDir(context: Context, assetPath: String, target: File) {
        val assets = context.assets.list(assetPath) ?: emptyArray()
        if (assets.isEmpty()) {
            // leaf file
            context.assets.open(assetPath).use { input ->
                FileOutputStream(target).use { out -> input.copyTo(out) }
            }
            return
        }
        target.mkdirs()
        for (name in assets) {
            copyAssetDir(context, "$assetPath/$name", File(target, name))
        }
    }
}
