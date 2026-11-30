# H7.1 Security, Authentication & Data Isolation Audit Report

**Scope:** Authentication KDF, owner data isolation, backup/manifest/FileProvider hygiene, debug-only diagnostics, and release configuration.

---

## 1. Local Authentication KDF Audit (Doc-to-Code Reconciled)
- **Finding:** Prior H7 documentation inaccurately described local password storage as "salted SHA-256".
- **Actual Code Verification (`PasswordHasher.kt`, `LocalAuthRepository.kt`)**:
  - Uses **`PBKDF2WithHmacSHA256`** (`SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")`) with random per-user cryptographic salt and constant-time `MessageDigest.isEqual(...)` verification.
  - Documentation (`README.md`, `KNOWN_LIMITATIONS.md`) updated to match actual `PBKDF2WithHmacSHA256` implementation.

## 2. Owner, Simulator & Replay Isolation
- All Room plans, sessions, sets, rep records, and calibrations are scoped by `ownerId`.
- `SetExecutionViewModel` cancels any owned physical tracking window on sign-out / unauthenticated state and validates `expectedOwnerId` in `SetDraftSavedStateCodec`.
- Genuine `SENSOR_TELEMETRY` is strictly separated from `SIMULATED_TELEMETRY` (`ExecutionEnvironmentKind.DEMO`) and diagnostic replay.
- `HardwareDiagnosticsScreen` and BLE capture export remain gated to debuggable builds.
- No private keys, keystores, or credentials are committed to the repository.
