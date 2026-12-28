package com.lumina.player

/** Stable IDs shared by the library, Settings and the backup schema. */
internal enum class VideoOrder(val label: String, val defaultDescending: Boolean) {
    Recent("Date added", true), Name("Name", false), Longest("Duration", true),
    Size("File size", true), Modified("Last modified", true), Resolution("Resolution", true),
    Type("Format", false), Path("Folder path", false),
}
internal fun luminaVideoOrder(value: String?): VideoOrder = VideoOrder.entries.firstOrNull { it.name == value } ?: VideoOrder.Recent
internal val luminaFolderSortLabels = listOf("Name A–Z", "Name Z–A", "Most videos", "Newest video", "Largest folders")

/** Duration appears once on each card; when the badge is not rendered, use details. */
internal fun luminaDurationInDetails(details: Boolean, badge: Boolean, thumbnails: Boolean): Boolean =
    details && !(badge && thumbnails)
