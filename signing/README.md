# Release signing

Release builds are signed with the key in this folder when these two files are present. Git
ignores both, so they never reach the repository.

- `bedsync-release.jks`: the key store.
- `keystore.properties`:

  ```properties
  storeFile=signing/bedsync-release.jks
  storePassword=...
  keyAlias=bedsync
  keyPassword=...
  ```

The first release (1.0) was signed with a key whose SHA-256 certificate digest is
`9190f2b81cb2f7baa061a45f72394bd36966024f91e48b874a86ff68dab8b72a`. Use that key to build updates
that install over it. Without these files, `assembleRelease` signs with the local debug key.

## GitHub Actions

The release workflow rebuilds both files from two repository secrets. Add them under
**Settings > Secrets and variables > Actions > New repository secret**:

| Secret | Value |
|---|---|
| `BEDSYNC_KEYSTORE_BASE64` | `bedsync-release.jks`, encoded as base64 |
| `BEDSYNC_KEYSTORE_PASSWORD` | `storePassword` from `keystore.properties` (the key password is the same) |

To encode the key store:

- Linux: `base64 -w0 bedsync-release.jks`
- macOS: `base64 -i bedsync-release.jks`
- Windows PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("bedsync-release.jks"))`

The workflow checks the APK's certificate against the digest above before it publishes anything.
