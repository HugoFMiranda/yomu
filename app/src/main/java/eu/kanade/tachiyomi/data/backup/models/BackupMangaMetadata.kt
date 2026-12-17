package eu.kanade.tachiyomi.data.backup.models

import eu.kanade.tachiyomi.data.database.models.MangaMetadata
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class BackupExternalLink(
    @ProtoNumber(1) var label: String,
    @ProtoNumber(2) var url: String,
    @ProtoNumber(3) var language: String? = null,
)

@Serializable
data class BackupExtraInfo(
    @ProtoNumber(1) var label: String,
    @ProtoNumber(2) var value: String,
)

internal fun BackupManga.getMetadata() = MangaMetadata(
    altTitles = altTitles,
    banner = banner,
    language = language,
    originalLanguage = originalLanguage,
    contentRating = contentRating?.let(SManga.ContentRating.entries::getOrNull)?.name,
    score = score?.coerceIn(0, 100),
    votes = votes?.takeIf { it >= 0 },
    externalLinks = externalLinks.map { MangaMetadata.Link(it.label, it.url, it.language) },
    extraInfo = extraInfo.map { MangaMetadata.Info(it.label, it.value) },
    trackers = trackers.mapNotNull { (key, id) ->
        SManga.Tracker.entries.find { it.name.equals(key, ignoreCase = true) }?.let { it.name to id }
    }.toMap(),
    views = views?.takeIf { it >= 0 },
    likes = likes?.takeIf { it >= 0 },
    followers = followers?.takeIf { it >= 0 },
    readingMode = readingMode?.let(SManga.ReadingMode.entries::getOrNull)?.name,
)

/** Returns the backup with [metadata] added, in the codes and keys Mihon's backups use. */
internal fun BackupManga.withMetadata(metadata: MangaMetadata) = copy(
    altTitles = metadata.altTitles,
    banner = metadata.banner,
    language = metadata.language,
    originalLanguage = metadata.originalLanguage,
    contentRating = SManga.ContentRating.entries.find { it.name == metadata.contentRating }?.ordinal,
    score = metadata.score,
    votes = metadata.votes,
    externalLinks = metadata.externalLinks.map { BackupExternalLink(it.label, it.url, it.language) },
    extraInfo = metadata.extraInfo.map { BackupExtraInfo(it.label, it.value) },
    trackers = metadata.trackers.mapKeys { (name, _) -> name.lowercase() },
    views = metadata.views,
    likes = metadata.likes,
    followers = metadata.followers,
    readingMode = SManga.ReadingMode.entries.find { it.name == metadata.readingMode }?.ordinal,
)
