package com.simoneluconi.revive360.settings

/** Where the phone's shared folders take what the app saves. */
enum class SavePlace {
    /** Photos in Pictures, videos in Movies: the system's own split. */
    SEPARATE,

    /** Photos and videos together in DCIM, next to the phone camera's. */
    DCIM,
}

/**
 * The folder the app saves to: a [name] inside the shared folders of [place]. RAW files always go
 * to Download, in a folder of the same name: the system keeps them out of the photo folders.
 */
data class SaveFolder(val place: SavePlace = SavePlace.SEPARATE, val name: String = DEFAULT_NAME) {

    /** Where photos go, as the system names it (Pictures/Revive360). */
    val photos: String get() = "${if (place == SavePlace.DCIM) DCIM else PICTURES}/$name"

    /** Where videos go. */
    val videos: String get() = "${if (place == SavePlace.DCIM) DCIM else MOVIES}/$name"

    /** Where RAW files and anything else go. */
    val others: String get() = "$DOWNLOAD/$name"

    /** How messages name it: the folder alone, or with DCIM when that is where it is. */
    val label: String get() = if (place == SavePlace.DCIM) photos else name

    companion object {
        const val DEFAULT_NAME = "Revive360"
        private const val PICTURES = "Pictures"
        private const val MOVIES = "Movies"
        private const val DCIM = "DCIM"
        private const val DOWNLOAD = "Download"
        private const val MAX_NAME = 60
        private val FORBIDDEN = Regex("[/\\\\:*?\"<>|\\p{Cntrl}]")

        /**
         * [typed] as a folder name, trimmed, or null when it can't be one: empty, too long, a dot
         * first (hidden from galleries) or a character file systems refuse, `/` included (one folder,
         * not a path).
         */
        fun cleanName(typed: String): String? {
            val name = typed.trim()
            return name.takeIf { it.isNotEmpty() && it.length <= MAX_NAME && !it.startsWith('.') && !FORBIDDEN.containsMatchIn(it) }
        }
    }
}
