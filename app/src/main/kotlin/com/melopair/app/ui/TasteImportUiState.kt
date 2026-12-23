package com.melopair.app.ui

import com.melopair.app.taste.TasteReviewItem

/** State for the "Bring your taste" import sheet. */
data class TasteImportUiState(
    val isSheetVisible: Boolean = false,
    val isImporting: Boolean = false,
    val statusText: String = "",
    val totalItems: Int = 0,
    val matchedItems: Int = 0,
    val hasProfile: Boolean = false,
    val profileTracks: Int = 0,
    val reviewItems: List<TasteReviewItem> = emptyList(),
    val error: String? = null
)
