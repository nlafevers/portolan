package com.portolan.app.data.importer

/** Outcome of a [MapImporter] call. Messages and reasons are sentences to show the user. */
sealed interface ImportResult {
    /** A new map row [id] was added (render state PENDING). */
    data class Imported(val id: String) : ImportResult

    /** The same file (by SHA-256) is already map [id]. */
    data class Duplicate(val id: String) : ImportResult

    /** A readable PDF without map coordinates. */
    data object NotGeoreferenced : ImportResult {
        const val MESSAGE =
            "This PDF has no map coordinates. Export it from QGIS with 'Create Geospatial PDF' ticked."
    }

    /** A PDF Portolan cannot use, such as an encrypted file or an unknown projection. */
    data class Unsupported(val reason: String) : ImportResult

    /** Anything else: an unreadable file, no folder, I/O or permission errors. */
    data class Failed(val message: String) : ImportResult
}
