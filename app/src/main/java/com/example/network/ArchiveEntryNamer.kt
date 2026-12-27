package com.example.network

/**
 * Ensures unique ZIP entry names when multiple shared files share the same display name.
 */
object ArchiveEntryNamer {
    fun uniqueName(rawName: String, usedNames: MutableSet<String>): String {
        val clean = rawName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "arquivo" }
        if (usedNames.add(clean)) return clean

        val dotIndex = clean.lastIndexOf('.')
        val base = if (dotIndex > 0) clean.substring(0, dotIndex) else clean
        val ext = if (dotIndex > 0) clean.substring(dotIndex) else ""

        var counter = 2
        while (true) {
            val candidate = "${base}_$counter$ext"
            if (usedNames.add(candidate)) return candidate
            counter++
        }
    }
}
