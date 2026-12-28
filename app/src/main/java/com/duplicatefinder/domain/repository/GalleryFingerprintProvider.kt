package com.duplicatefinder.domain.repository

import com.duplicatefinder.domain.model.GalleryFingerprint

interface GalleryFingerprintProvider {
    suspend fun getGalleryFingerprint(folders: Set<String>): GalleryFingerprint
}
