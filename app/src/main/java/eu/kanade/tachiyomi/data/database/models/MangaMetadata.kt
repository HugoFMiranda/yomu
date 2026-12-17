package eu.kanade.tachiyomi.data.database.models

import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.Serializable

/**
 * What a source can tell about a manga since tachiyomix 1.7. Nothing queries it, so it's stored as
 * JSON in a single column. Enums are kept by name, and one this version doesn't know is dropped.
 */
@Serializable
data class MangaMetadata(
    val altTitles: List<String> = emptyList(),
    val banner: String? = null,
    val language: String? = null,
    val originalLanguage: String? = null,
    val contentRating: String? = null,
    val score: Int? = null,
    val votes: Int? = null,
    val externalLinks: List<Link> = emptyList(),
    val extraInfo: List<Info> = emptyList(),
    val trackers: Map<String, String> = emptyMap(),
    val views: Long? = null,
    val likes: Long? = null,
    val followers: Long? = null,
    val readingMode: String? = null,
) {
    @Serializable
    data class Link(val label: String, val url: String, val language: String? = null)

    @Serializable
    data class Info(val label: String, val value: String)

    fun encode(): String? = MetadataJson.encode(serializer(), this, DEFAULT)

    companion object {
        private val DEFAULT = MangaMetadata()

        fun decode(value: String?): MangaMetadata = MetadataJson.decode(serializer(), value, DEFAULT)
    }
}

fun SManga.toMetadata() = MangaMetadata(
    altTitles = altTitles,
    banner = banner?.ifEmpty { null },
    language = language?.ifEmpty { null }?.lowercase(),
    originalLanguage = originalLanguage?.ifEmpty { null }?.lowercase(),
    contentRating = contentRating?.name,
    score = rating?.score?.coerceIn(0, 100),
    votes = rating?.votes?.takeIf { it >= 0 },
    externalLinks = externalLinks.map { MangaMetadata.Link(it.label, it.url, it.language) },
    extraInfo = extraInfo.map { MangaMetadata.Info(it.label, it.value) },
    trackers = trackers.mapKeys { (tracker, _) -> tracker.name },
    views = stats.views?.takeIf { it >= 0 },
    likes = stats.likes?.takeIf { it >= 0 },
    followers = stats.followers?.takeIf { it >= 0 },
    readingMode = readingMode?.name,
)

fun SManga.applyMetadata(metadata: MangaMetadata) {
    altTitles = metadata.altTitles
    banner = metadata.banner
    language = metadata.language
    originalLanguage = metadata.originalLanguage
    contentRating = SManga.ContentRating.entries.find { it.name == metadata.contentRating }
    rating = metadata.score?.let { SManga.Rating(it, metadata.votes) }
    externalLinks = metadata.externalLinks.map { SManga.ExternalLink(it.label, it.url, it.language) }
    extraInfo = metadata.extraInfo.map { SManga.ExtraInfo(it.label, it.value) }
    trackers = metadata.trackers.mapNotNull { (name, id) ->
        SManga.Tracker.entries.find { it.name == name }?.let { it to id }
    }.toMap()
    stats = SManga.Stats(metadata.views, metadata.likes, metadata.followers)
    readingMode = SManga.ReadingMode.entries.find { it.name == metadata.readingMode }
}
