package com.duplicatefinder.domain.repository

import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.GalleryFingerprint
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.ScanMode
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory cache of the most recent duplicate scan so screens can share the
 * result instead of re-running the full hashing pipeline. With 80k+ image
 * libraries a redundant re-scan is the single most expensive operation in the
 * app, so the scan result is computed once and consumed everywhere.
 */
@Singleton
class ScanResultStore @Inject constructor() {

    data class Snapshot(
        val groups: List<DuplicateGroup>,
        val folders: Set<String>,
        val scanMode: ScanMode,
        val similarityThreshold: Float,
        val fingerprint: GalleryFingerprint,
        val timestampMillis: Long
    )

    @Volatile
    private var snapshot: Snapshot? = null

    /** [fingerprint] must be taken before the scan so changes made during it invalidate. */
    fun save(
        groups: List<DuplicateGroup>,
        folders: Set<String>,
        scanMode: ScanMode,
        similarityThreshold: Float,
        fingerprint: GalleryFingerprint
    ) {
        snapshot = Snapshot(
            groups = groups,
            folders = folders,
            scanMode = scanMode,
            similarityThreshold = similarityThreshold,
            fingerprint = fingerprint,
            timestampMillis = System.currentTimeMillis()
        )
    }

    /**
     * Returns the snapshot only if the scan configuration and the gallery are
     * unchanged. The threshold is irrelevant to exact-only scans.
     */
    fun get(
        folders: Set<String>,
        scanMode: ScanMode,
        similarityThreshold: Float,
        fingerprint: GalleryFingerprint
    ): Snapshot? {
        val current = snapshot ?: return null
        return current.takeIf {
            it.folders == folders &&
                it.scanMode == scanMode &&
                (scanMode == ScanMode.EXACT || it.similarityThreshold == similarityThreshold) &&
                it.fingerprint == fingerprint
        }
    }

    /** Keeps the snapshot in sync after the app removes [removed] from the gallery. */
    fun updateGroups(groups: List<DuplicateGroup>, removed: Collection<ImageItem>) {
        val current = snapshot ?: return
        snapshot = current.copy(groups = groups, fingerprint = current.fingerprint.minus(removed))
    }

    fun clear() {
        snapshot = null
    }
}
