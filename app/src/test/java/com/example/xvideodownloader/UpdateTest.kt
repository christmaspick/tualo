package com.example.xvideodownloader

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class UpdateTest {
    private val commit = "a".repeat(40)
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val manifest =
        """{"versionCode":17,"version":"1.7.1","commit":"$commit","bytes":3,"sha256":"$hash"}"""

    @Test
    fun localizedNotesAndFallback() {
        val localized = manifest.dropLast(1) + ""","notes":{"zh-Hant":"新版","en":"New features"}}"""
        val offer = requireNotNull(newerRelease(localized, 16))
        assertEquals("新版", offer.details("zh-Hant"))
        assertEquals("New features", offer.details("zh-Hans"))
        assertNull(newerRelease(manifest, 16)?.details("en"))
    }

    @Test
    fun noDowngradeOrRepeat() {
        assertNull(newerRelease(manifest, 17))
        assertNull(newerRelease(manifest, 18))
    }

    @Test
    fun newerApk() {
        val update = requireNotNull(newerRelease(manifest, 16))
        assertEquals("tualo-1.7.1-arm64-v8a-release.apk", update.filename)
        val out = ByteArrayOutputStream()
        val steps = mutableListOf<Int>()
        update.copyChecked("abc".byteInputStream(), out) { steps.add(it) }
        assertEquals("abc", out.toString())
        assertEquals(100, steps.last())
    }

    @Test
    fun rejectUnsafePathsAndBadMetadata() {
        for (raw in
            listOf(
                manifest.replace(commit, "main"),
                manifest.replace("1.7.1", "../payload"),
                manifest.replace(hash, "x"),
                manifest.replace(":3,", ":150000000,"),
            )) {
            assertThrows(IllegalArgumentException::class.java) { newerRelease(raw, 16) }
        }
    }

    @Test
    fun rejectTruncatedOversizedOrModified() {
        val update = requireNotNull(newerRelease(manifest, 16))
        for (data in listOf("ab", "abcd", "abd")) {
            assertThrows(IllegalStateException::class.java) {
                update.copyChecked(data.byteInputStream(), ByteArrayOutputStream()) {}
            }
        }
    }

    @Test
    fun verifyCacheWithoutCopy() {
        val update = requireNotNull(newerRelease(manifest, 16))
        update.copyChecked("abc".byteInputStream(), null) {}
        assertThrows(IllegalStateException::class.java) {
            update.copyChecked("bad".byteInputStream(), null) {}
        }
    }
}
