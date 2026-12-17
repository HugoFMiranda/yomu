package eu.kanade.tachiyomi.data.database.tables

object MangaTable {

    const val TABLE = "mangas"

    const val COL_ID = "_id"

    const val COL_SOURCE = "source"

    const val COL_URL = "url"

    const val COL_ARTIST = "artist"

    const val COL_AUTHOR = "author"

    const val COL_DESCRIPTION = "description"

    const val COL_GENRE = "genre"

    const val COL_TITLE = "title"

    const val COL_STATUS = "status"

    const val COL_THUMBNAIL_URL = "thumbnail_url"

    const val COL_FAVORITE = "favorite"

    const val COL_LAST_UPDATE = "last_update"

    const val COL_INITIALIZED = "initialized"

    const val COL_VIEWER = "viewer"

    const val COL_CHAPTER_FLAGS = "chapter_flags"

    const val COL_UNREAD = "unread"

    const val COL_HAS_READ = "has_read"

    const val COL_BOOKMARK_COUNT = "bookmark_count"

    const val COL_CATEGORY = "category"

    const val COL_HIDE_TITLE = "hideTitle"

    const val COL_DATE_ADDED = "date_added"

    const val COL_FILTERED_SCANLATORS = "filtered_scanlators"

    const val COL_UPDATE_STRATEGY = "update_strategy"

    const val COL_NOTES = "notes"

    // Not called "memo" so it can't collide with the chapter column of that name in the
    // raw queries that select `mangas.*` alongside placeholder chapter columns.
    const val COL_MEMO = "manga_memo"

    // What sources can tell since tachiyomix 1.7, as JSON. Prefixed for the same reason.
    const val COL_METADATA = "manga_metadata"

    val createTableQuery: String
        get() =
            """CREATE TABLE $TABLE(
            $COL_ID INTEGER NOT NULL PRIMARY KEY,
            $COL_SOURCE INTEGER NOT NULL,
            $COL_URL TEXT NOT NULL,
            $COL_ARTIST TEXT,
            $COL_AUTHOR TEXT,
            $COL_DESCRIPTION TEXT,
            $COL_GENRE TEXT,
            $COL_TITLE TEXT NOT NULL,
            $COL_STATUS INTEGER NOT NULL,
            $COL_THUMBNAIL_URL TEXT,
            $COL_FAVORITE INTEGER NOT NULL,
            $COL_LAST_UPDATE LONG,
            $COL_INITIALIZED BOOLEAN NOT NULL,
            $COL_VIEWER INTEGER NOT NULL,
            $COL_HIDE_TITLE INTEGER NOT NULL,
            $COL_CHAPTER_FLAGS INTEGER NOT NULL,
            $COL_DATE_ADDED LONG,
            $COL_FILTERED_SCANLATORS TEXT,
            $COL_UPDATE_STRATEGY INTEGER NOT NULL DEFAULT 0,
            $COL_NOTES TEXT,
            $COL_MEMO TEXT,
            $COL_METADATA TEXT

            )"""

    val createUrlIndexQuery: String
        get() = "CREATE INDEX ${TABLE}_${COL_URL}_index ON $TABLE($COL_URL)"

    val createLibraryIndexQuery: String
        get() = "CREATE INDEX library_${COL_FAVORITE}_index ON $TABLE($COL_FAVORITE) " +
            "WHERE $COL_FAVORITE = 1"

    val addHideTitle: String
        get() = "ALTER TABLE $TABLE ADD COLUMN $COL_HIDE_TITLE INTEGER DEFAULT 0"

    val addDateAddedCol: String
        get() = "ALTER TABLE $TABLE ADD COLUMN $COL_DATE_ADDED LONG DEFAULT 0"

    val addFilteredScanlators: String
        get() = "ALTER TABLE $TABLE ADD COLUMN $COL_FILTERED_SCANLATORS TEXT"

    val addUpdateStrategy: String
        get() = "ALTER TABLE $TABLE ADD COLUMN $COL_UPDATE_STRATEGY INTEGER NOT NULL DEFAULT 0"

    val addNotes: String
        get() = "ALTER TABLE $TABLE ADD COLUMN $COL_NOTES TEXT"

    val addMemo: String
        get() = "ALTER TABLE $TABLE ADD COLUMN $COL_MEMO TEXT DEFAULT NULL"

    val addMetadata: String
        get() = "ALTER TABLE $TABLE ADD COLUMN $COL_METADATA TEXT DEFAULT NULL"
}
