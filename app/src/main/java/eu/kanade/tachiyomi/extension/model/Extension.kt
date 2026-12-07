package eu.kanade.tachiyomi.extension.model

import android.graphics.drawable.Drawable
import eu.kanade.tachiyomi.source.Source
import kotlinx.serialization.Serializable

sealed class Extension {

    abstract val name: String
    abstract val pkgName: String
    abstract val versionName: String
    abstract val versionCode: Long
    abstract val libVersion: Double
    abstract val lang: String?
    abstract val isNsfw: Boolean

    data class Installed(
        override val name: String,
        override val pkgName: String,
        override val versionName: String,
        override val versionCode: Long,
        override val libVersion: Double,
        override val lang: String,
        override val isNsfw: Boolean,
        val pkgFactory: String?,
        val sources: List<Source>,
        val icon: Drawable?,
        val hasUpdate: Boolean = false,
        val isObsolete: Boolean = false,
        val isShared: Boolean,
        val repoUrl: String? = null,
        /** SHA-256 digests of the certificates the installed apk is signed with. */
        val signatureHashes: List<String> = emptyList(),
    ) : Extension()

    data class Available(
        override val name: String,
        override val pkgName: String,
        override val versionName: String,
        override val versionCode: Long,
        override val libVersion: Double,
        override val lang: String,
        override val isNsfw: Boolean,
        val apkUrl: String,
        val iconUrl: String,
        val sources: List<AvailableSource>,
        val repoUrl: String,
        /**
         * SHA-256 digest of the certificate the repo signs its apks with, or null when the repo
         * doesn't publish one.
         */
        val signingKey: String? = null,
    ) : Extension()

    @Serializable
    data class AvailableSource(
        val name: String,
        val id: Long,
        val lang: String,
        val baseUrl: String,
    )

    data class Untrusted(
        override val name: String,
        override val pkgName: String,
        override val versionName: String,
        override val versionCode: Long,
        override val libVersion: Double,
        val signatureHash: String,
        override val lang: String? = null,
        override val isNsfw: Boolean = false,
    ) : Extension()
}

/**
 * Whether this listing comes from a repo that signs with a key the installed extension is signed
 * with. A listing whose repo publishes no key can't be checked, so it isn't ruled out.
 */
fun Extension.Available.isSignedLike(installed: Extension.Installed): Boolean {
    val key = signingKey ?: return true
    if (installed.signatureHashes.isEmpty()) return true
    return installed.signatureHashes.any { it.equals(key, ignoreCase = true) }
}

/**
 * The listing [this] extension can update from: the same package, from a repo signed with the
 * installed extension's key, highest version first.
 */
fun Extension.Installed.findUpdateCandidate(available: List<Extension.Available>): Extension.Available? {
    return available
        .filter { it.pkgName == pkgName && it.isSignedLike(this) }
        .maxByOrNull { it.versionCode }
}
