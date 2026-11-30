# Update channels and the in-app updater

Status: plan, nothing built. Written first so the channels are agreed before releases are tagged a certain way.

## The two apps

| App | Package | Who it is for | Updates from |
| --- | --- | --- | --- |
| Stable (with a beta option) | `io.github.intelati26.simplemodelview` | everyone | normal GitHub releases; with "Include beta releases" on, pre-releases too |
| Alpha (every push to `main`) | `io.github.intelati26.simplemodelview.alpha` | the owner, testing | the rolling `alpha` release |

They install side by side (different package ids). Each app updates only itself and only from its own channel. The updater never moves a phone from one app to the other; "Install the stable app" can be a plain link later.

## Releases on GitHub

| Kind | Tag | GitHub flag | Name shown in the app |
| --- | --- | --- | --- |
| Stable | `v1.0.0` | normal release | `1.0.0` |
| Beta | `v1.1.0-beta.1` | pre-release | `1.1.0-beta.1` |
| Alpha | `alpha` (one rolling release, its APK replaced on each push to `main`) | pre-release | `0.5.2-next` (the last release, then `-next`); the build number and commit in About and in the notes |

Today's `v0.5.x` releases are betas in everything but name. They stay as pre-releases until a first stable is cut, so the beta switch has to be on to see them.

## Version codes (the only rule Android enforces)

Android installs an update only if its `versionCode` is higher, and refuses a lower one. So the code is computed, never typed:

- **Stable and beta** (same app, same signing key): `code = major*1,000,000 + minor*10,000 + patch*100 + stage`, where `stage` is 99 for a stable release and the beta number (1 to 98) for a beta. So `1.1.0-beta.1` (1,010,001) is above `1.0.0` (1,000,099) and below `1.1.0` (1,010,099).
  - The existing codes (21 for 0.5.2) are lower than every code this gives for 0.5.x and later (0.5.2 stable would be 50,299), so nothing already installed is refused.
- **Alpha:** the Actions run number plus a fixed offset above anything already installed on a phone (checked first; a debug build with a higher code would be refused). The alpha app is its own package, so its codes need not relate to the others.
- The name is only for display. **The updater compares the number.**

## The updater (both apps, one code path)

A channel is a small value: package id, which releases it reads, how it reads the build number.

1. **Check** (on open at most once a day, and a manual "Check now"): the public GitHub Releases API (no key; the unauthenticated limit is far above one check a day).
   - Stable app: `/releases` filtered to non-drafts; pre-releases only when the beta switch is on; the newest by version code.
   - Alpha app: the `alpha` release.
2. **Compare** the release's build number (written in the release notes as `versionCode: N`, or a small `latest.json` next to the APK) with the installed `versionCode`. Higher means an update is available, even if the name is identical (`0.5.2-next` twice).
3. **Download** the asset into the app's cache over HTTPS, with progress. Verify the size and a SHA-256 given in the release notes.
4. **Install** through `PackageInstaller` (`REQUEST_INSTALL_PACKAGES`). The first time Android asks to allow installs from this app; after that each update is one confirm tap, and on Android 12 and later an update to an app this app installed can go through without one.
5. **Remember** the last build seen, so a build already skipped is not downloaded again.

Android also checks the signature: only an APK signed with the installed app's key installs, so a tampered download cannot. The release key signs stable and beta; the dev key signs the alpha (both already exist).

## Settings and screens

- Settings, "Updates": the channel in use (read only), "Include beta releases" (stable app only), "Check now", the last check and result.
- A banner on Overview when an update is waiting: "Update available: 0.5.3 (build 22)", a button to download and install, a line on what changed (the release notes' first lines).
- The beta switch's text says what happens when it is turned off while on a beta: Android will not install a lower code, so the app stays on the beta until the next stable.

## Workflow changes

- `android.yml`: a push to `main` that passes replaces the APK on the `alpha` release (and writes `latest.json` with the build number, the SHA-256 and the `changes` lines). Pull requests still run the tests and lint, but do not publish.
- `release.yml`: takes a `beta` flag (or reads it from the version); a stable is a normal release, a beta is a pre-release. The version code comes from the formula above, not from `build.gradle.kts`.
- `build.gradle.kts`: reads the code and name from properties CI passes in; local builds keep working with a default.

## Order of work

1. Version code formula and the name (Gradle, both workflows), with a test of the formula (stable above beta, a beta above the last stable, the existing 21 below all of them).
2. The rolling `alpha` release and `latest.json` (with the one-line-per-family changes).
3. The updater and its Settings rows: the beta line first, then the alpha app on the same code.
4. (Later) the beta switch.
5. Stable later, when there is one.

## Decisions

1. **No stable for now.** The `v0.5.x` line stays the beta line (pre-releases, the release app) indefinitely. Nothing is built for stable yet; the beta switch and the stable app only matter once there is a stable, so they wait. The updater's first version reads the beta releases (and the rolling alpha for the alpha app). The channel value in the code leaves room for stable later.
2. **Changelog: one line per change family.** Each release and each alpha build carries a short list, one line for each family of change (for example "Widgets: ...", "GFS: ...", "Overview: ..."), not one line per commit. It is written into the release notes and also into `latest.json` as a `changes` list, so the update banner can show the same lines. The family lines come from the commit subjects' leading word (the text before the colon), joined into one sentence each; a push with a commit that has no family prefix lands under "Other".
3. **The "nightly alpha" is today's action build.** No schedule: every push to `main` that passes builds the alpha and replaces the APK on the rolling `alpha` release (so the tag is `alpha`, not `nightly`; the word "nightly" stays only in conversation). The alpha app's name is still `0.5.2-next` and the numeric build counter is the Actions run number.

## Still open

- Whether `latest.json` is worth shipping next to each APK (it holds the build number, the SHA-256 and the `changes` list, so the app need not parse release notes). Leaning yes.
