# Releasing Portolan

Releases are built and published by GitHub Actions
([`.github/workflows/release.yml`](../.github/workflows/release.yml)). Pushing a tag such as
`v0.2.0` runs the unit tests, builds a release APK signed with the Portolan release key, and
publishes it on the repository's Releases page as `portolan-0.2.0.apk`, with a SHA-256
checksum file and release notes generated from the commits since the previous release.

## The release key

Every release must be signed with the same key. Android refuses to update an installed app
with an APK signed by a different key. If the key is lost, the app has to be uninstalled to
move to a newer version. Your maps, tracks and settings are safe in the Portolan folder, so
nothing is lost, but every map has to render again. Keep at least two backups of the
keystore file and its password somewhere other than this computer, for example a password
manager plus an offline copy.

The key is never committed: `*.jks`, `*.keystore` and `release-key/` are git-ignored. The
workflow reads it from three repository secrets (**Settings → Secrets and variables →
Actions → New repository secret**):

| Secret | Value |
| --- | --- |
| `PORTOLAN_KEYSTORE_BASE64` | The keystore file, base64-encoded on a single line |
| `PORTOLAN_KEYSTORE_PASSWORD` | The keystore password (the key uses the same password) |
| `PORTOLAN_KEY_ALIAS` | The key alias, `portolan` |

To create a new key (only ever needed once):

```bash
keytool -genkeypair -keystore portolan-release.jks -storetype PKCS12 -alias portolan \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Portolan"
base64 -w0 portolan-release.jks > portolan-release.jks.base64
```

## Cutting a release

1. In `app/build.gradle.kts`, increase `versionCode` by one and set `versionName` to the new
   version. Android only installs an update whose `versionCode` is higher than the installed
   one.
2. Commit the change and push it to `main`.
3. Tag the commit with `v` followed by exactly the `versionName`, and push the tag:

   ```bash
   git tag v0.2.0
   git push origin v0.2.0
   ```

4. Watch the run under the repository's **Actions** tab. When it finishes, the release
   appears under **Releases**. The workflow stops without publishing if the tag does not
   match `versionName`, if a secret is missing, or if a unit test fails.

The first release can use the current `versionName`, `0.1.0`, so step 1 is not needed for
tag `v0.1.0`.

### Without a local clone

Steps 1 and 2 can be a pull request. For step 3, the tag can be made on github.com, from a
phone too:

1. Open the repository's **Releases** page and choose **Draft a new release**.
2. Under **Choose a tag**, type the new tag (for example `v0.1.1`) and choose **Create new
   tag on publish**. Leave the target as `main`.
3. Set the title to `Portolan 0.1.1`, choose **Generate release notes**, and choose
   **Publish release**.

Publishing creates the tag, which starts the workflow. When it finishes, the signed APK and
its checksum are attached to that release. If the workflow stops (for example because the tag
does not match `versionName`), the release stays without an APK: delete the release and its
tag, fix the problem and publish again.

## Building a signed APK locally

The build reads the same three values from environment variables. Without them,
`assembleRelease` produces an unsigned APK.

```bash
export PORTOLAN_KEYSTORE_FILE=/path/to/portolan-release.jks
export PORTOLAN_KEYSTORE_PASSWORD='...'
export PORTOLAN_KEY_ALIAS=portolan
./gradlew assembleRelease
# app/build/outputs/apk/release/app-release.apk
```

## Debug and release builds on the same phone

Debug builds use the application ID `com.portolan.app.debug` and release builds use
`com.portolan.app`, so both can be installed at once. They keep separate app data.
