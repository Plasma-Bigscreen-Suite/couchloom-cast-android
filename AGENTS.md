# Couchloom Cast for Android: notes for contributors

The phone sender for Couchloom Cast. The receiver, the TV app and the wire contract live in
[couchloom-cast](https://github.com/Plasma-Bigscreen-Suite/couchloom-cast) (`protocol/CONTRACT.md`).
Read `README.md` and `docs/SCREENS.md` first.

## Rules

- Never mention an AI assistant or its vendor in commits, pull requests, code, comments or docs;
  no co-author trailers or tool-attribution lines.
- No Google Play services, Firebase, Google Cast SDK or any other Google client library: the app
  must work on GrapheneOS without them. No account, no cloud relay, no background listener.
- The contract belongs to couchloom-cast. `contract/fixtures` is a stamped copy
  (`contract/STAMP`, `contract/SHA256SUMS`); never edit it by hand: refresh it with
  `tools/refresh-contract.sh`, and ask for contract changes in couchloom-cast's
  `protocol/CHANGES.md`.
- Fixtures and the pictures in `design/` are sample data (Alpine Light, Living Room TV,
  7KQ4-MXD2, cast.home.example), for tests and screenshots only. Production starts empty.
- Never draw or imitate system surfaces (permission dialogs, the Sharesheet, the media-controls
  notification, the MediaProjection consent): the app opens the real ones.
- No signing key, keystore or password in the repository.
- Seconds on every wire interface.

## CI rules (shared CI, shreyasajj/ci)

- Commit messages follow Conventional Commits (`feat:`, `fix:`, `docs:` ...); they decide the next
  release's version.
- Third-party actions are pinned to a full commit SHA and run on node24.
- Every dependency CI installs is pinned, indirect ones included: lock files (Gradle versions in
  `gradle/libs.versions.toml`, the wrapper with its checksum), never a `+` or range version.
  New releases arrive only through Dependabot, after its 7-day cooldown.
- Reporting stays read-only: report jobs read and comment, they never change the repository.
- The required check is `report / CI passed`; keep the job id `report` in `ci.yml`.
- The shared workflows stay at `shreyasajj/ci/...@latest`; their CodeQL `actions/unpinned-tag` alerts are
  dismissed. Don't edit a `uses: ...@latest` line or the lines right after it: CodeQL would see a new
  alert. `tools/check_codeql_fingerprints.py` (CI's lint job) fails such a change.
- Release APKs are signed with the owner's key only in CI (`SIGNING_*` secrets) and checked with
  `apksigner` there; the in-app updater installs only APKs signed with the installed app's key.
- 100% combined line coverage, gated in CI (`gates: combined=100`). No coverage exclusions without
  a one-line reason next to them (`coverageExcludes` in `app/build.gradle.kts`) and a row in
  `docs/COVERAGE.md`; only code that cannot run off a device may be excluded.

## Test levels

Each level is its own directory under `app/src/test/` and its own CI job
(`-Pcouchloom.testLevel=<level>`); shared fakes live in `app/src/test/support/`.

- **unit** (`unit/`): pure Kotlin logic, no Android framework: core models, parsing, reducers,
  state machines.
- **component** (`component/`): one part with its framework, under Robolectric or with real local
  sockets: Compose screens through `createComposeRule`, the app controller with a scripted
  receiver API, the pinned client against a local TLS server, the Activity, services, discovery,
  the Keystore sealer, QR and transfer.
- **integration** (`integration/`): the network stack and the controller end to end against
  `FakeReceiver`, which speaks the contract's JSON from `contract/fixtures` over real TLS and the
  events WebSocket on loopback.

Every test asserts behaviour. Code no path reaches is deleted rather than covered.
