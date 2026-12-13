# Firestore rules tests (BZ)

Security-rules tests for `../firestore.rules` using
`@firebase/rules-unit-testing` against the Firestore emulator.
These are **code + docs only** in the repo: `node_modules/` is
gitignored and must never be committed (the GitHub-API push helper
does not read `.gitignore`, so do not create `node_modules/` inside
the project tree before a push — install in a copy elsewhere, or
delete it before pushing).

## Run

```bash
cd firestore-tests
npm ci
npm test   # pretest copies ../firestore.rules + ../firestore.indexes.json
           # here (firebase-tools refuses paths outside the project
           # dir); copies are gitignored. Runs:
           # firebase emulators:exec --only firestore "node --test rules.test.mjs rules_extra_final2.test.mjs"
```

Requires Node 18+ and a JDK for the Firestore emulator. No Firebase
project or Blaze plan is needed; the emulator runs locally with the
fake project id `mashy-rules-test`.

## Coverage

- Create without geohash → denied (old clients must update)
- Extra `lat`/`lng`/`accuracy` key → denied (coordinates never stored)
- Bad `deleteAt` (≠ expiresAt + 7d) → denied
- Accept after expiry → denied; accept by blocked user → denied
- Early `OPEN -> EXPIRED` → denied; after expiry → allowed, status only
- 1001-char message → denied; 1000 chars → allowed
- Valid paths: NOW/PLANNED create, accept, creator cancel,
  participant message, owner profile + stats, owner-only blocked mirror
- Profile whitelist: location/token/extra keys and negative stats denied
- Legacy merge write deleting `fcmToken` allowed; pre-BZ doc creator-cancel allowed, accept/expire denied; accept-own and unauthenticated read denied
- `rules_extra_final2.test.mjs` (final-2 review gaps): reports are
  anti-fabrication (reporter must be a participant, `reportedUid`
  the other participant, <= 128 chars), the doc id must be
  `reporterUid_requestId` (dedupe; a repeat report is a denied
  update), reports stay write-only; message `deleteAt` must be
  absent, the parent request's `deleteAt`, or within
  `(request.time, request.time + 30d]` (100-years-ahead denied)

## Release order (Mahmoud, console)

1. Create composite index `walkRequests: status ASC, kind ASC, geohash5 ASC, expiresAt ASC` (also in `../firestore.indexes.json`) and wait until Enabled.
2. Distribute the BZ APK. Until step 3, creating requests fails honestly (old rules whitelist rejects v2 fields) and pre-BZ requests are not shown as incoming or acceptable (no geohash5/expiresAt); my own pre-BZ requests can still be cancelled.
3. Publish `../firestore.rules` (Firestore → Rules → paste → Publish).
4. Create TTL policy on `walkRequests.deleteAt` (Google Cloud Console → Firestore → TTL). Deletion lags up to ~24h past `deleteAt`; queries always filter `expiresAt`, so correctness never depends on TTL.
