# Release signing and key rotation

Through 3.3.1 the app was signed with the Android debug key. From 3.3.2 it is signed with a release key, and the debug key stays in a lineage as its ancestor. Phones that have an older build update in place and keep their data.

## Sign a release

```bash
./gradlew :app:assembleRelease
tools/sign-release.sh app/build/outputs/apk/release/app-release.apk app-release-signed.apk
```

The script prints the certificates it verified. Expect v2, v3 and v3.1 verified and two signers:

- minSdk 33 and up: the **release** key (`054e0e21…81d10`).
- API 24 to 32: the old **debug** key (`d72ce0e4…309a7`). These phones keep the key they installed with.

Phones below API 28 (Android 8.1) cannot read a lineage and take the old-key signature. Once nobody is left on the old key, drop the lineage and sign with the release key alone.

## Where the keys are

Nothing is in the repo. All files are in `~/.config/jukes/` (mode 600); override with `JUKES_KEYS`.

| File | What |
|---|---|
| `release-signing.env` | `KS` (path of the release keystore, `~/AS SIGN/juke.jks`, PKCS12, alias `key0`), `ALIAS`, `PASS`, optional `KEYPASS` |
| `lineage` | the rotation proof, old debug key then release key |
| `debug-keystore.bak` | copy of `~/.android/debug.keystore`, the first signer |

Losing the release key or the debug key means no update can install over what users have. Back up this folder somewhere private (a password manager or an encrypted drive), not into a repo.

## Developer phones: what changes

Once a phone has taken a rotated APK it will refuse an APK signed with the debug key alone (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`), because rollback to the old key is off in the lineage. Debug builds from `./gradlew :app:assembleDebug` are signed with the debug key only. To put a debug build on such a phone, run it through the script first:

```bash
tools/sign-release.sh app/build/outputs/apk/debug/app-debug.apk /tmp/jukes-debug-signed.apk
adb install -r /tmp/jukes-debug-signed.apk
```

Debug builds stay debuggable, so `run-as` keeps working.

## Checked

On an API 37 emulator: installed the debug-key build, wrote a file into the app's data, installed the rotated APK over it with `adb install -r`. The file was still there and the package's signature was the release key with the debug key in its past signatures. Installing the debug-key-only APK back over it failed, as described above.
