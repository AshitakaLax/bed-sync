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
