package eu.kanade.tachiyomi.extension.api

import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.source.legacyLangOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.protobuf.ProtoNumber

/**
 * Extension store index (v2), served either as protobuf or as JSON. Mirrors the model Mihon
 * reads from `repo.json` -> `index_v2`.
 */
@Serializable
data class NetworkExtensionStore(
    @ProtoNumber(1) val name: String = "",
    @ProtoNumber(2) val badgeLabel: String = "",
    @ProtoNumber(3) val signingKey: String = "",
    @ProtoNumber(4) val contact: Contact? = null,
    @ProtoNumber(5) val iconUrl: String? = null,
    @ProtoNumber(101) val extensionList: ExtensionList? = null,
    @ProtoNumber(102) val extensionListUrl: String? = null,
) {
    @Serializable
    data class Contact(
        @ProtoNumber(1) val website: String = "",
        @ProtoNumber(2) val discord: String? = null,
    )

    @Serializable
    data class ExtensionList(
        @ProtoNumber(1) val extensions: List<StoreExtension> = emptyList(),
    )

    @Serializable
    data class StoreExtension(
        @ProtoNumber(1) val name: String,
        @ProtoNumber(2) val packageName: String,
        @ProtoNumber(3) val resources: Resources,
        @ProtoNumber(4) val extensionLib: String,
        @ProtoNumber(5) val versionCode: Long,
        @ProtoNumber(6) val versionName: String,
        @ProtoNumber(7) val contentWarning: ContentWarning = ContentWarning.UNSPECIFIED,
        @ProtoNumber(8) val sources: List<StoreSource> = emptyList(),
    )

    @Serializable
    data class Resources(
        @ProtoNumber(1) val apkUrl: String,
        @ProtoNumber(2) val iconUrl: String = "",
    )

    @Serializable
    data class StoreSource(
        @ProtoNumber(1) val id: Long,
        @ProtoNumber(2) val name: String,
        @ProtoNumber(3) val language: String,
        @ProtoNumber(4) val homeUrl: String = "",
        @ProtoNumber(5) val mirrorUrls: List<String> = emptyList(),
        @ProtoNumber(7) val message: String? = null,
    )

    @Suppress("Unused")
    enum class ContentWarning {
        @ProtoNumber(0)
        @JsonNames("CONTENT_WARNING_UNSPECIFIED")
        UNSPECIFIED,

        @ProtoNumber(1)
        @JsonNames("CONTENT_WARNING_SAFE")
        SAFE,

        @ProtoNumber(2)
        @JsonNames("CONTENT_WARNING_MIXED")
        MIXED,

        @ProtoNumber(3)
        @JsonNames("CONTENT_WARNING_NSFW")
        NSFW,
    }
}

fun NetworkExtensionStore.ExtensionList.toAvailableExtensions(
    repoUrl: String,
    signingKey: String?,
): List<Extension.Available> {
    return extensions.map { extension ->
        val langs = extension.sources.map { legacyLangOf(it.language) }.toSet()
        Extension.Available(
            name = extension.name.substringAfter("Tachiyomi: "),
            pkgName = extension.packageName,
            versionName = extension.versionName,
            versionCode = extension.versionCode,
            libVersion = extension.extensionLib.toDouble(),
            lang = if (langs.size == 1) langs.first() else "all",
            isNsfw = extension.contentWarning >= NetworkExtensionStore.ContentWarning.MIXED,
            apkUrl = extension.resources.apkUrl,
            iconUrl = extension.resources.iconUrl,
            sources = extension.sources.map { source ->
                Extension.AvailableSource(
                    name = source.name,
                    id = source.id,
                    lang = legacyLangOf(source.language),
                    baseUrl = source.homeUrl,
                )
            },
            repoUrl = repoUrl,
            signingKey = signingKey,
        )
    }
}
