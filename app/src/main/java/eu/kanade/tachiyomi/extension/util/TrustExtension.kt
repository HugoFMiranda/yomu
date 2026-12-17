package eu.kanade.tachiyomi.extension.util

import android.content.pm.PackageInfo
import androidx.core.content.pm.PackageInfoCompat
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.extension.api.toRepoBaseUrl
import eu.kanade.tachiyomi.extension.model.Extension
import timber.log.Timber
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Decides which extensions may be loaded: those signed with the key of a repo the user added, and
 * those the user trusted one by one.
 */
class TrustExtension(
    private val preferences: PreferencesHelper = Injekt.get(),
) {

    fun isTrusted(pkgInfo: PackageInfo, signatureHashes: List<String>): Boolean {
        val pkgName = pkgInfo.packageName
        val signatureHash = signatureHashes.last()
        val key = "$pkgName:${PackageInfoCompat.getLongVersionCode(pkgInfo)}:$signatureHash"
        if (key in preferences.trustedExtensions().get()) return true

        val repoKeys = getRepoKeys()
        return signatureHashes.any { it.lowercase() in repoKeys } && !hasSignatureChanged(pkgName, signatureHash)
    }

    /**
     * Returns true if [pkgName] was previously trusted or loaded under a *different* signature than
     * [signatureHash]. This is a stronger signal than a plain first-time "untrusted" prompt: the
     * extension's signing certificate changed since the user last approved it, which is what a
     * compromised repo re-signing/swapping a known extension would look like.
     */
    fun hasSignatureChanged(pkgName: String, signatureHash: String): Boolean {
        val trusted = preferences.trustedExtensions().get()
            .map { it.split(":") }
            .filter { it.size == 3 && it[0] == pkgName }
            .map { it[2] }
        val known = preferences.knownExtensionSignatures().get()
            .filter { it.startsWith("$pkgName:") }
            .map { it.substringAfter(":") }
        // Trusting an extension replaces what it was trusted with before, so that outranks what was known
        return trusted.ifEmpty { known }.any { it != signatureHash }
    }

    fun trust(pkgName: String, versionCode: Long, signatureHash: String) {
        preferences.trustedExtensions().let { exts ->
            // Remove previously trusted versions
            val removed = exts.get().filterNot { it.startsWith("$pkgName:") }.toSet()
            exts.set(removed + "$pkgName:$versionCode:$signatureHash")
        }
    }

    fun revokeAll() {
        preferences.trustedExtensions().delete()
    }

    /** Remembers what [extensions] are signed with, for [hasSignatureChanged] to compare to later. */
    @Synchronized
    fun rememberSignatures(extensions: List<Extension.Installed>) {
        val signatures = extensions
            .mapNotNull { extension -> extension.signatureHashes.lastOrNull()?.let { extension.pkgName to it } }
            .toMap()
        val known = preferences.knownExtensionSignatures().get()
        val updated = known.filterNot { it.substringBefore(":") in signatures }.toSet() +
            signatures.map { (pkgName, signatureHash) -> "$pkgName:$signatureHash" }
        if (updated != known) preferences.knownExtensionSignatures().set(updated)
    }

    /**
     * Starts trusting extensions signed with [signingKey], the one the repo at [repoBaseUrl] publishes.
     *
     * Only the first key a repo publishes is accepted. If a repo is taken over and starts publishing
     * another one, its extensions have to be trusted by hand, until the user adds the repo again.
     */
    @Synchronized
    fun rememberRepoKey(repoBaseUrl: String, signingKey: String) {
        val repo = repoBaseUrl.toRepoId()
        val key = signingKey.lowercase()
        if (!key.matches(SHA256_REGEX) || repo !in getRepoIds()) return

        val keys = preferences.extensionRepoKeys()
        val knownKey = keys.get().find { it.substringAfter(SEPARATOR) == repo }?.substringBefore(SEPARATOR)
        if (knownKey == null) {
            keys.set(keys.get() + "$key$SEPARATOR$repo")
        } else if (knownKey != key) {
            Timber.w("$repoBaseUrl changed its signing key, so its extensions aren't trusted automatically")
        }
    }

    /** Forgets the keys of repos the user removed. */
    @Synchronized
    fun forgetRemovedRepos() {
        val repos = getRepoIds()
        val keys = preferences.extensionRepoKeys()
        val remaining = keys.get().filter { it.substringAfter(SEPARATOR) in repos }.toSet()
        if (remaining != keys.get()) keys.set(remaining)
    }

    /** Signing keys of the repos the user has right now. */
    private fun getRepoKeys(): Set<String> {
        val repos = getRepoIds()
        return preferences.extensionRepoKeys().get()
            .filter { it.substringAfter(SEPARATOR) in repos }
            .map { it.substringBefore(SEPARATOR) }
            .toSet()
    }

    private fun getRepoIds(): Set<String> = preferences.extensionRepos().get().map { it.toRepoId() }.toSet()

    private fun String.toRepoId(): String = toRepoBaseUrl().lowercase()

    private companion object {
        const val SEPARATOR = "|"
        val SHA256_REGEX = Regex("[0-9a-f]{64}")
    }
}
