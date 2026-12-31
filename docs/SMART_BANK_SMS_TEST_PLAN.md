# Smart Bank SMS Directory — Test Plan

- Upgrade a schema-32 database to schema 33 and verify all existing assets, income, expenses, SMS import fingerprints and balance-sync rows remain unchanged.
- Verify the new connection table stores a salted SHA-256 identity hash and masked account only, never a full account/card identifier or raw SMS body.
- Verify personal templates contain bounded plain-text markers and never persist an example SMS body.
- A masked card or four-digit suffix must not be accepted as a stable account identity; two accounts at the same bank must not be silently conflated.
- The new home entry must open the bank directory while the existing SMS import button still opens the original importer.
- Parser tests must reject OTP/service messages and ambiguous deposit/withdrawal direction; unknown currency must remain unknown.
- The new hub accepts only manually shared or pasted text; it does not query the SMS inbox, request SMS permissions, upload samples, or run background jobs.
- Built-in patterns are provisional until tested against anonymized user-confirmed examples and synthetic regression fixtures.
