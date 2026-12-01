# Mashy debug signing key — DO NOT DELETE, REGENERATE, OR REPLACE

`debug.keystore` is the ONE stable signing key for every debug build of
Mashy. The CI workflow signs `assembleDebug` with it (see
`app/build.gradle.kts`, `signingConfigs { getByName("debug") … }`).

Why it exists: every GitHub Actions runner generates its own temporary
debug key, so before this file each CI build was signed with a different
key and Android refused to install the new APK over the old one
("source is different" / signature mismatch) — Mahmoud had to uninstall
and lost all his data every time. With this fixed key, updates install
over the old version and data survives.

Rules:
- Never regenerate this file. A new key = the same problem all over again.
- Never delete it. If it is lost, the next build cannot update the
  installed app and one more uninstall becomes unavoidable.
- This is a DEBUG key only (standard debug credentials: alias
  `androiddebugkey`, passwords `android`). It must never be used for a
  release / Play Store build — a release needs its own separate key.
