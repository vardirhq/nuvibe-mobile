# Android release signing

Nuvibe's release workflow builds a signed APK and Android App Bundle from version tags.

## Required repository secrets

Add these GitHub Actions secrets:

- `NUVIBE_KEYSTORE_BASE64`: base64-encoded release keystore
- `NUVIBE_KEYSTORE_PASSWORD`: keystore password
- `NUVIBE_KEY_ALIAS`: signing key alias
- `NUVIBE_KEY_PASSWORD`: signing key password

Example for encoding an existing keystore on Linux/macOS:

```bash
base64 -w 0 nuvibe-release.jks
```

On macOS, where `-w` is unavailable:

```bash
base64 < nuvibe-release.jks | tr -d '\n'
```

Do not commit the keystore or passwords to the repository.

## Publishing a release

Create and push a semantic-version tag:

```bash
git tag v1.0.0
git push origin v1.0.0
```

The workflow will:

1. derive `versionName` from the tag,
2. derive a monotonic `versionCode` from the Git commit count,
3. restore the keystore from GitHub Actions secrets,
4. build and sign both APK and AAB,
5. run release lint,
6. verify the APK signature,
7. generate SHA-256 checksums,
8. publish the files on a GitHub Release.

The workflow can also be run manually for validation. Manual runs upload signed artifacts but do not create a GitHub Release.
