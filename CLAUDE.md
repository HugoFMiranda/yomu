# CLAUDE.md

Guidance for Claude Code sessions working in this repo.

## Commit conventions

- Use Conventional Commits (`fix:`, `feat:`, `docs:`, `chore:`, etc.) for
  every commit message.
- Never add Claude as author or co-author. No `Co-Authored-By: Claude`
  trailer, no author override — commits stay under the user's own git
  identity.

## What this is

Fork of TachiyomiJ2K (Android manga reader, Kotlin + Jetpack Compose),
rebranded as **Yomu** (`com.hugofm.yomu`, deep-link scheme `yomu`, releases
via `HugoFMiranda/yomu`). See `REBRAND_PLAN.md` for the original spec.
Firebase is fully removed. Tracker OAuth intent-filters intentionally keep
the upstream `tachiyomi`/`tachiyomij2k` schemes — they must match the
redirect URIs registered with the upstream OAuth client IDs the app still
uses. All icons derive from `artwork/yomu-icon.svg`; debug builds override only
the launcher background colour. The legacy PNG mipmaps are unreachable (see
minSdk below) but still ship.

**minSdk is 26 and must not go below 24.** Under API 24 D8 desugars default
interface methods: the body is moved out and the interface method becomes
abstract in our dex. Extensions are built against the unmodified libraries
and don't override those methods, so they die with `AbstractMethodError`
(hit in the wild on `kotlinx.serialization.internal.GeneratedSerializer.
typeParametersSerializers()`). 26 matches Mihon, which is what extensions
target. To check a built APK:
`dexdump -d classes.dex | grep -A3 GeneratedSerializer` — the method must not
be `PUBLIC ABSTRACT`.

## Environment

- Android SDK: `/var/www/tachiomi/android-sdk` (not the default
  `~/Android/sdk`). Export before any gradle/adb command:
  ```bash
  export ANDROID_SDK_ROOT=/var/www/tachiomi/android-sdk
  export ANDROID_HOME=/var/www/tachiomi/android-sdk
  ```
- This is a shared VPS (also runs unrelated production apps: next-server
  instances, php-fpm, artisan queue workers). **3.7GB RAM total, no
  dedicated headroom.** Don't assume a dev-laptop-sized box.

## Build memory constraints (read before building)

This box repeatedly OOMs on `assembleDebug` (all flavors) because:
- The default `assembleDebug` target builds `dev` + `standard` flavors in
  parallel, each spawning its own Kotlin compile daemon (~1.3GB RSS each).
  Two of those alone exceed available RAM.
- `kapt` spawns a *separate* Kotlin daemon from the main compile task even
  with `kotlin.compiler.execution.strategy=in-process` set — that flag only
  covers the main compile, not kapt stub generation.
- Compose compiler's IR lowering pass (`DeepCopyIrTreeWithSymbols`) is
  heap-hungry on this codebase; 2048M was not enough even for a single
  flavor, single-worker build. Bumped to `org.gradle.jvmargs=-Xmx3072M` in
  `gradle.properties` and set `kapt.use.worker.api=false` to consolidate
  kapt into the same JVM instead of spawning its own daemon.

**Recommended build command on this box**:
```bash
export ANDROID_SDK_ROOT=/var/www/tachiomi/android-sdk
export ANDROID_HOME=/var/www/tachiomi/android-sdk
./gradlew assembleStandardDebug --no-daemon --max-workers=1 \
  -Dkotlin.compiler.execution.strategy=in-process --console=plain
```
Single flavor (`assembleStandardDebug`, not `assembleDebug`), single
worker, no parallel flavor builds. Even so this box's compile could still
OOM depending on what else is running — check `free -h` and `ps aux
--sort=-%mem` first; kill stray `KotlinCompileDaemon`/`K2JVMCompiler`
processes left over from prior failed attempts before retrying (they don't
die on their own for up to 2h idle timeout and will stack with a new
attempt).

If it's still tight: this may genuinely need building on a bigger machine
(local dev machine or CI) rather than this VPS — don't burn excessive time
tuning JVM flags past this point, hardware is the ceiling, not config.

## Known-fixed issue: OkHttp pre-release version

App was pinned to `okhttp3` `5.0.0-alpha.11` (see `app/build.gradle.kts`),
an unstable pre-release whose internal ABI differs from stable releases.
This broke dynamically-loaded extension APKs (classloader mismatch on
OkHttp internals) — symptom was crashes on extension install/load.

Fix (see git history, branch `fix/okhttp-stable-version`): bumped to
`5.3.2` (stable) + removed alpha-only internal API usage
(`okhttp3.internal.toImmutableList()`) in `MangaUpdates.kt`, replaced with
plain `.toList()`. Also needed `-Xskip-metadata-version-check` kotlin
compiler flag once the newer okhttp's kotlin-stdlib metadata outpaced this
project's kotlinc version.

## SDK levels

`compileSdk` is 36 because `okhttp-android` 5.4.0 refuses to be consumed by a
project compiling against less (AAR metadata check, hard failure). AGP 8.9.3
predates API 36, so `android.suppressUnsupportedCompileSdk=36` is set in
`gradle.properties`. `targetSdk` is still 34 — raising it opts into new
runtime behavior and is a separate, riskier change. Mihon is on 37/36 with
AGP 9.

## Extension-facing library versions

okhttp, okio, jsoup, kotlinx-coroutines and kotlinx-serialization are **provided to
extensions at runtime** — extensions compile against Mihon's versions and get
ours. Keep them matched to `mihonapp/mihon`'s `gradle/libs.versions.toml`,
or extensions calling anything newer die with `NoSuchMethodError` /
`NoClassDefFoundError` (real case: Comick Live calls
`BuildersKt.runBlockingK`, which only exists in coroutines 1.11.0).

Known gap: okhttp is held at 5.4.0 while Mihon is on 5.5.1.
`okhttp-android` 5.5.1 requires compileSdk 37, and AGP 8.9.3 can't resolve
the SDK's `platforms;android-37.0` package (it looks for `android-37`).
Bump okhttp together with the AGP 9 upgrade.

To audit an APK against real extensions: parse the dex method-id table of a
few keiyoushi extension APKs, subtract what they define themselves, and check
the remaining references in `Leu/kanade/tachiyomi/`, `Lokhttp3/`,
`Lkotlinx/`, `Lorg/jsoup/` against the classes and methods our dex defines.
`app/src/main/java/eu/kanade/tachiyomi/util/system/ChildFirstPathClassLoader.kt`
is what makes the extension's own copies win where it bundles any.

## Extensions

Extensions are separate APKs loaded at runtime.
`app/src/main/java/eu/kanade/tachiyomi/extension/util/ExtensionLoader.kt`
matches them via intent-filter action, not hardcoded package name — safe
to change `applicationId` without breaking extension compatibility.

The extension system is aligned with mihonapp/mihon (loader + source-api):
extensions-lib **1.3–1.6** accepted, lib version read from manifest
metadata (`tachiyomix.extensionLib`) with versionName fallback, extensions
run in Mihon's `ChildFirstPathClassLoader`, and app-side fetches go through
the combined `Source.getMangaUpdate` API (its default bridges old suspend/
Rx extensions). When touching this area, port from Mihon rather than
patching legacy J2K code. ExtensionManager/Installer UI flows remain J2K.

The source API is tachiyomix **1.7**, although Mihon's loader and every
extension still declare 1.6: extensions find the 1.7 members by reflection,
one at a time, and start using each one they find. So never add a 1.7+
member without handling what extensions then put in it.
- `SMangaUpdate` holds suspend callbacks. The fetching may happen in
  `.manga()`/`.chapters()`, so call them inside the error handling.
- New manga/chapter fields that nothing queries live as JSON in
  `manga_metadata`/`chapter_metadata` (`MangaMetadata`, `ChapterMetadata`),
  so a new one needs no migration. Backups use Mihon's proto numbers.
- Adding a chapter column means adding a `Null as` line to
  `getAllRecentsType`, or its UNION breaks the recents tab.
- A page from a source may have no index: number pages ourselves.
- `related`, `musicRequest` and music playback are accepted but unused, like
  in Mihon. Marking chapters with music is a setting, off by default.

Repo signing keys (from the v2 store index, else `repo.json` meta) are
enforced like Mihon: a downloaded apk must be signed with its repo's key
before it's installed, and an installed extension is only offered updates
from repos whose key it's signed with. Unlike Mihon, repos that publish no
key at all (bare `index.min.json`) are still accepted, unchecked.

Loading follows Mihon: in the background, again whenever repos, trust or the
NSFW setting change, and a failed extension is listed with its reason.
- Extensions signed with an added repo's key are trusted. `TrustExtension`
  keeps the first key a repo publishes and, unlike Mihon, never takes a later
  one by itself, nor a changed signature of a known extension.
- `SourceManager`'s getters block until sources are loaded, since most callers
  can't suspend and would take "not loaded yet" for "not installed". Don't
  read `installedExtensionsFlow.value` early: use `awaitLoaded()` or
  `getInstalledExtensions()`. Nothing that runs while an extension is created
  may call either.

`CloudflareInterceptor` follows Mihon's, except the challenge-event bridge:
Mihon uses an isolated JS world (androidx.webkit 1.18); we're on 1.14, so it
uses an origin-scoped `addWebMessageListener`, falling back to
`addJavascriptInterface`. Revisit if webkit gets bumped.

## Rebrand in progress

Full plan, file-by-file, in `REBRAND_PLAN.md`. Read it before doing any
branding/identity/signing/CI work — it has exact line numbers, acceptance
criteria per change, and flags what NOT to do (e.g. don't stand up a new
Firebase project, just remove it — only one usage site in the whole
codebase).
