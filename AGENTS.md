# Kagami development rules

## The database schema is frozen

- Keep the existing Room database at version 1. Do not change tables, columns, types, defaults, keys, indices, relationships, views or database file name. Do not add a second database, migrations, runtime DDL or destructive fallback.
- Use existing events and read-only projections for new statistics. Keep historical event codes and existing backups readable. Never wipe or rewrite user history to make a feature work.
- If a request would require a schema change, explain the trade-off and propose an implementation with the existing schema. Only an explicit change to this rule by the owner can authorize a different schema.
- The reference in `contracts/room-v1.json` comes from Kagami 0.7.0 (2a7a7a7). Do not regenerate, replace or bypass the reference to make a check pass. Both publishing workflows must verify the generated schema before signing.

## Delivery

- Use GitHub Actions for Android compilation and tests on the owner's project. Check the exact commit, signing result and published main-stable asset.
- Keep data local by default, collect only enabled sources and preserve the existing Kagami / ikna visual language.
