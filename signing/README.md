# Debug signing key

`debug.keystore` signs every debug APK, so a new one installs over the old one. It is **not** in git: this repo is public, and anyone holding the key could make an APK that Android accepts as an update to yours.

Put the file here before building an APK to share. `debug-cert.sha256` is its public fingerprint, and `scripts/build-apk.sh` refuses to build with any other key.
