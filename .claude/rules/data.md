---
paths:
  - "app/src/main/java/com/fitzy/torio/data/**"
  - "app/src/main/java/com/fitzy/torio/diagnostics/**"
---
# Storage + diagnostics rules
- Never open an encrypted `torio.db` without its key (`DbCipher.fallbackName`): Android's corruption handler deletes the file.
- Schema changes need a Room migration and a new `app/schemas` JSON. Never use destructive migration.
- Every diagnostic text part goes through `Redactor`. Logging stays off by default.
