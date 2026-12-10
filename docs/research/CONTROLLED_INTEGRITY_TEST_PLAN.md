# Controlled APK Signature & Runtime Integrity Test Lab

**Repository:** `msmt2018/ApkSignatureKillerX`  
**Status:** proposed implementation plan  
**Scope:** owned applications, explicitly authorized test builds, read-only evidence, and defensive validation.

## 1. Safety and scope

This lab evaluates whether an application's signature, file-integrity, runtime-integrity, and server-side authorization controls detect controlled faults. It does not implement third-party signature forgery, stealth hooks, RASP suppression, security-signal falsification, or network verdict rewriting.

All fault injection is confined to a purpose-built test APK and mock/test backend. Production builds must not include test switches, test trust anchors, debug endpoints, or fault-injection components.

## 2. Repository layout

```text
lab/
  README.md
  app-fixture/
    src/main/
    src/androidTest/
  detector-fixture/
    src/main/
    src/androidTest/
  evidence-core/
    src/main/
    src/test/
  native-evidence/
    src/main/cpp/
    src/androidTest/
  backend/
    contract/
    mock-server/
    integration-tests/
  corpus/
    manifest.md
    expected-results/
docs/research/
  CONTROLLED_INTEGRITY_TEST_PLAN.md
```

Keep `evidence-core` and `native-evidence` independent from the legacy mutation library. The diagnostics-only build must not load or initialize `libkillerx`.

## 3. Evidence model

Use a versioned, append-only observation model. Do not treat client observations as authoritative proof.

Suggested Kotlin model:

```kotlin
enum class EvidenceStatus {
    OBSERVED,
    PLATFORM_REPORTED,
    SERVER_VERIFIED,
    PARTIAL,
    UNSUPPORTED,
    FAILED
}

enum class EvidenceKind {
    PACKAGE_SIGNING,
    APK_STRUCTURE,
    FILE_DIGEST,
    RUNTIME_MODULE,
    DEBUG_STATE,
    INTEGRITY_TOKEN,
    SERVER_POLICY
}

data class EvidenceRecord(
    val schemaVersion: Int = 1,
    val kind: EvidenceKind,
    val status: EvidenceStatus,
    val observedAtEpochMs: Long,
    val source: String,
    val attributes: Map<String, String> = emptyMap(),
    val errorCode: String? = null
)
```

Rules:
- Never store raw Play Integrity tokens in evidence records or logs.
- Redact paths, account identifiers, and other sensitive values.
- Bound attribute count and string lengths.
- Include provenance and API level.
- A client-reported status must never be upgraded to `SERVER_VERIFIED` by client code.

## 4. Android signing evidence

Implement a read-only collector:

- API 28+: collect `SigningInfo` scheme version, multiple-signer flag, current signer certificate SHA-256 fingerprints, and signing-certificate history fingerprints.
- Older API levels: collect the legacy signature observation and mark the evidence as legacy/limited.
- Do not mutate `PackageInfo`, `SigningInfo`, Parcel contents, certificate bytes, or digest results.
- Do not use MD5 as an authorization decision.
- Distinguish a missing field from an empty value and from an unsupported API.

Unit and instrumentation cases:
1. Single signer.
2. Multiple current signers.
3. Rotated signer with expected history.
4. Legacy API behavior.
5. Package metadata unavailable.
6. Certificate encoding failure.
7. Unsupported or unexpected scheme version.

## 5. APK structure corpus

Use platform-supported signing tools and known-good test artifacts to create a read-only corpus. The parser reports structure; it does not rewrite, resign, patch, or repair APKs.

Corpus categories:
- v1-only compatibility fixture where supported by the test environment.
- v2 fixture.
- v3 fixture with a test signing lineage.
- v4 APK plus matching idsig.
- Missing idsig.
- APK/idsig pair mismatch.
- Truncated ZIP.
- Malformed Signing Block.
- Unsupported algorithm identifier.
- Multiple-signer fixture.

For each artifact record:
- SHA-256 of the complete fixture.
- Tool and tool version used to create/inspect it.
- Expected scheme and signer metadata.
- Android API/device matrix.
- Expected platform install result.
- Parser result and explicit limitations.

Do not distribute production signing keys. Generate ephemeral lab keys and keep them outside the repository.

## 6. Runtime integrity detector fixture

The detector fixture is a deliberately small owned app with independently testable controls:

- Build identity and version metadata.
- Read-only loaded-module inventory.
- Read-only process/debug state where supported.
- App-private asset integrity.
- Native library build ID and ELF metadata.
- Runtime observation status and failure reporting.

Controlled fault cases must be implemented as test-only fixture variants, not as mechanisms to hide or defeat detection:
- Modified test asset.
- Unexpected test module loaded by the fixture.
- Debuggable build versus non-debuggable build.
- Missing native library.
- Invalid evidence serialization.
- Unsupported platform API.
- Collector timeout or permission denial.

Expected output is a detector result with a reason code, not an attempt to suppress the detector or conceal the fault.

## 7. Network and backend validation

The backend is the authority for protected actions. Client-side checks are advisory telemetry only.

Proposed request contract:

```json
{
  "schemaVersion": 1,
  "challengeId": "server-issued-one-time-id",
  "requestHash": "base64url-sha256",
  "integrityToken": "<transmitted directly; never logged>"
}
```

Backend requirements:
- Authenticate the client session.
- Issue a cryptographically random, short-lived, single-use challenge.
- Verify request binding against the server's expected request hash.
- Decode and validate the Play Integrity token through Google's server API.
- Check package identity, certificate digest, app recognition, licensing, and the device verdicts required by the product's risk policy.
- Enforce expiry and replay prevention in server storage.
- Apply authorization to the specific business action; do not make a global permanent trust decision.
- Return a minimal decision and opaque reason code.
- Never accept a client-provided `verified=true` field as proof.

Integration test cases:
1. Valid token and matching challenge.
2. Wrong request hash.
3. Expired challenge.
4. Reused challenge.
5. Wrong package identity.
6. Unexpected certificate digest.
7. Invalid token.
8. Backend unavailable.
9. Google verification unavailable.
10. Valid integrity verdict but insufficient business authorization.

Use a mock verifier in local CI. Real Google verification belongs in an explicitly configured staging environment.

## 8. CI gates

Separate results by evidence class:

| Gate | Required result |
|---|---|
| Kotlin unit tests | Evidence model, redaction, parser contracts |
| Android instrumentation | SigningInfo and fixture behavior |
| Native build | ABI-specific compile/link success |
| Static ELF checks | ELF class, build ID, LOAD alignment |
| Emulator install tests | Platform acceptance/rejection of fixtures |
| Backend integration | Binding, expiry, replay and policy tests |
| Release audit | No test keys, tokens, debug endpoints, or fault switches |

A diagnostics-only CI success does not prove that the legacy interception library compiles or works. Keep these statuses separate.

## 9. Implementation sequence

### P0 — Evidence foundation
- Add versioned evidence types and redaction tests.
- Ensure no token or token fragment reaches Logcat.
- Keep diagnostics independent from legacy mutation code.

### P1 — SigningInfo collector
- Add API-gated read-only collector.
- Add single/multiple signer and rotation test fixtures.
- Report unsupported and partial states explicitly.

### P2 — APK structure corpus
- Generate lab-only artifacts.
- Record hashes and expected platform outcomes.
- Add parser contract tests and malformed-input tests.

### P3 — Runtime detector fixture
- Add owned test app and detector.
- Add controlled fault variants.
- Measure detection, false positives, false negatives, and unsupported cases.

### P4 — Backend validation
- Add challenge lifecycle and mock verifier.
- Add staging integration with Google verification.
- Enforce action-level authorization and replay rejection.

### P5 — Device matrix
- Test supported Android API levels and OEM devices.
- Test arm64-v8a and x86_64; include 4 KB and 16 KB page-size environments where available.
- Publish exact device/build identifiers and test logs with secrets redacted.

## 10. Acceptance criteria

The lab is complete only when:
- Every result has source, timestamp, API level, and status.
- Client observations cannot impersonate server verification.
- Token material is never logged or committed.
- All fault injection is limited to owned test fixtures.
- Test artifacts have reproducible hashes and expected outcomes.
- CI reports compilation, emulator, device, and backend results separately.
- No production bypass, stealth, or suppression code is introduced.
