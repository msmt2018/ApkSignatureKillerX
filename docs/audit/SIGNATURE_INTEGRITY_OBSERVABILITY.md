# Signature & Integrity Observability Upgrade

## 1. Objective

Build a read-only, end-to-end evidence pipeline for signature and integrity verification in applications and test environments that the operator owns or is authorized to inspect.

The system correlates five layers:

1. Android Framework package metadata and Binder transport.
2. Java/Kotlin and native cryptographic operations.
3. JNI, ELF loading, file access, and APK Signing Block provenance.
4. Client network request construction, response parsing, and application decisions.
5. An owned verification service that records independent server-side evidence.

The deliverable is an observability and compatibility diagnostics system. It must not replace verification results, forge signatures or certificates, rewrite digests, falsify server responses, or suppress integrity failures.

## 2. Non-goals and safety invariants

- No hooks that change the return value or arguments of PackageManager, cryptographic APIs, Binder transactions, native crypto functions, or network APIs.
- No APK signature forgery, signer substitution, certificate spoofing, integrity verdict spoofing, or third-party anti-tamper/attestation bypass.
- No mutation of APK bytes, Signing Block contents, digest input, verification state, HTTP response bodies, or application business decisions.
- No collection of private keys, authorization tokens, passwords, raw credentials, or unrestricted request/response bodies.
- Instrumentation must be opt-in, bounded, and limited to owned test builds or explicitly authorized test targets.
- When a layer cannot be observed without invasive system modification, report the visibility gap instead of silently installing a global hook.

## 3. Architecture

### 3.1 Components

| Component | Responsibility | Boundary |
|---|---|---|
| `kxdiagnostics` | Native process, ELF, JNI, page-size and loader metadata | Read-only; independent from `libkillerx` |
| Framework observer | PackageManager/PackageInfo/SigningInfo call metadata | Public API wrappers and test instrumentation |
| Crypto observer | Algorithm/provider/operation outcome metadata | Instrumented call sites; never exports key material |
| APK provenance reader | APK Signing Block, ZIP entry and file identity metadata | Read-only parser; no byte modification |
| Network observer | Request/response metadata and correlation IDs | Owned client interceptors/adapters |
| Test verification service | Independent request, certificate and token validation records | Test-only endpoint and synthetic credentials |
| Correlation store | Ordered, redacted event stream | Bounded local test artifact |

### 3.2 Event envelope

All observers emit a common versioned event envelope:

- `schemaVersion`: integer, initially 1.
- `eventId`: random per-event identifier.
- `traceId`: per verification-flow correlation identifier.
- `parentEventId`: optional causal parent.
- `timestampElapsedNanos`: monotonic timestamp.
- `wallClockMillis`: diagnostic wall clock.
- `process`: PID, UID, package, process ABI.
- `layer`: framework, crypto, native, apk, network, server.
- `operation`: stable operation name.
- `source`: API/provider/library/call-site label where available.
- `inputMetadata`: lengths, encodings, algorithm names, file identity, and redacted provenance only.
- `result`: success, failure, unavailable, or partial; never a fabricated verdict.
- `error`: exception class, errno, or normalized error code.
- `privacyFlags`: redaction and truncation metadata.

Do not put raw token values, private keys, full certificate DER, full APK contents, or request bodies into the event stream. Use explicit allowlists and bounded hashes for test fixtures only.

## 4. Track A — Android Framework signature observation

### 4.1 API flow to model

Record the app-side call chain and the metadata returned by:

- `PackageManager.getPackageInfo(...)`
- `PackageInfo.signingInfo`
- `SigningInfo.apkContentsSigners`
- `SigningInfo.signingCertificateHistory`
- `PackageInfo.signatures` on legacy compatibility paths
- Binder proxy/stub boundaries used by the platform package service
- Parcel transaction metadata and typed object decoding

### 4.2 Event fields

- Requested package name (subject to privacy policy).
- Requested flag set / API overload.
- Caller UID and process identity.
- API level and target SDK.
- Binder interface descriptor and transaction code only where safely available.
- Parcel byte count and object type summary, never raw Parcel dumps.
- Returned signer count, certificate encoding length, digest algorithm label, and normalized API result.
- Exception class and permission/visibility failure category.

### 4.3 Implementation approach

Start with explicit wrapper APIs in the owned sample application and test fixtures. Add platform-version compatibility tests for legacy `signatures` and modern `signingInfo` semantics. Binder/Parcel tracing is metadata-only and must not patch system_server or rewrite transactions.

## 5. Track B — Cryptographic operation observation

### 5.1 Java and Kotlin APIs

Observe call-site metadata for:

- `MessageDigest.getInstance`, `update`, `digest`, `reset`
- `Signature.getInstance`, `initVerify`, `update`, `verify`
- `CertificateFactory` and `X509Certificate` parsing/inspection
- `Certificate.verify` and certificate-chain validation results

Capture algorithm/provider names, input byte counts, output lengths, operation duration, exception category, and boolean verification result as returned by the real provider.

### 5.2 Native cryptography

For owned native test binaries, collect symbol/provider metadata and call-site instrumentation around supported EVP/BoringSSL operations. Record algorithm identifiers, context lifecycle, input lengths, result codes, and error-queue categories. Do not dump key structures, key bytes, plaintext secrets, or mutable crypto contexts.

### 5.3 Algorithm policy

- MD5 and SHA-1 are classified as legacy/weak for collision-resistant integrity use; their presence is an observation, not an automatic proof of vulnerability.
- SHA-256, SHA-384, and SHA-512 are recorded distinctly.
- Distinguish a file checksum, APK content digest, certificate fingerprint, message authentication code, and digital signature. They are not interchangeable.
- Record the actual verification primitive and trust policy rather than inferring that a digest comparison is a signature verification.

## 6. Track C — Native runtime, ELF, file and APK provenance

Correlate the cryptographic event with the bytes and binary that supplied its input.

### 6.1 JNI and dynamic loader

Extend the existing isolated `kxdiagnostics` contract with bounded read-only metadata:

- JNI library load availability and load failure category.
- Loaded ELF path, ABI, ELF class, build ID where present, and PT_LOAD alignment.
- Dynamic linker mapping identity and load timestamp where observable.
- JNI bridge method and native module identity.
- Runtime page size and 4 KB / 16 KB compatibility evidence.

Do not enumerate or expose unrelated application secrets or memory contents.

### 6.2 File provenance

For APK and certificate files, record canonicalized path category, device/inode where permitted, file size, modification time, read offset/length, and read outcome. Do not log arbitrary file contents.

### 6.3 APK Signing Block

Implement a read-only parser/inspector that reports:

- ZIP End of Central Directory location and consistency.
- APK Signing Block start/end offsets and size consistency.
- Recognized v2/v3/v3.1 signer block IDs and unknown block IDs.
- Signer count and bounded certificate metadata.
- Digest/signature algorithm identifiers and declared digest lengths.
- Structural parse errors and unsupported scheme markers.

The inspector must not rewrite ZIP offsets, signer records, digests, signatures, or APK bytes. Parsing structure is not equivalent to cryptographic verification; report those as separate events.

## 7. Track D — Network integrity observation

### 7.1 Supported client stacks

Provide opt-in adapters for:

- OkHttp application/network interceptors.
- `HttpURLConnection` wrappers.
- Cronet request callbacks and metrics APIs.
- gRPC client interceptors and call listeners.

### 7.2 Request lifecycle

For each request, emit a correlated sequence:

1. Request created.
2. URL host/path category and method recorded.
3. Header names and safe allowlisted values recorded.
4. Body length and content type recorded; body content omitted by default.
5. TLS peer certificate chain metadata and SHA-256 certificate fingerprints recorded.
6. Request sent / transport result.
7. Response status, protocol, content length and bounded parsing outcome.
8. Application decision event emitted by an explicit application-level callback.

Never change request fields, response bytes, TLS trust decisions, token validation results, or application decisions.

### 7.3 Correlation

Propagate a random test-only `traceId` through an approved diagnostic header. The server must treat this header as correlation metadata only, not as authentication or authorization.

## 8. Track E — Owned server verification experiment

Create a separate test service and synthetic client identity. The service records independent observations:

- Trace ID and server receive timestamp.
- Request method/path and normalized body length.
- Digest algorithm label and server-computed digest for a fixed test payload.
- TLS peer certificate SHA-256 fingerprint and certificate validation result.
- Token identifier (non-secret stable test ID), issuer, audience, expiry and validation result.
- Server verification decision and normalized failure reason.
- Client-reported final state, received through a separate telemetry event and explicitly marked as client-reported.

The server must never store raw bearer tokens or private keys. Use short-lived synthetic tokens and test certificates. Client-reported state is not authoritative server evidence; compare the two records to detect disagreement.

### 8.1 Test cases

- Valid synthetic certificate and token.
- Expired token.
- Wrong audience / issuer.
- Untrusted test certificate.
- Request body length mismatch.
- Unsupported or legacy digest algorithm.
- Server timeout and malformed response.
- Client parser failure after a valid server response.
- Server rejection followed by a client-side UI/business state report.

These are controlled negative tests against the owned service, not bypass scenarios.

## 9. Cross-layer correlation model

A single test verification flow should produce a causal graph:

`PackageInfo lookup → signer metadata → certificate parse → digest/signature operation → APK/file provenance → request construction → TLS peer metadata → server token/certificate validation → client response parse → application decision`

Every edge must be supported by a shared trace ID, parent event ID, or explicit timestamp relationship. Do not infer causality solely from close timestamps.

## 10. Privacy, reliability and performance

- Default to metadata-only capture.
- Redact authorization, cookie, token, key, and personal data fields.
- Bound event count, string length, map entries, and artifact size.
- Use monotonic time for durations and wall time only for cross-system correlation.
- Treat missing instrumentation as `unavailable`, not `success`.
- Never let diagnostic exceptions change the original application operation.
- Keep diagnostic storage separate from production business state.
- Add sampling and explicit opt-in controls for performance-sensitive builds.

## 11. Delivery phases

### Phase 0 — Stabilize current JNI diagnostics lane

- Fix diagnostics-only Gradle Prefab isolation so x86_64 does not resolve ByteHook artifacts.
- Keep `kxdiagnostics` separate from `libkillerx`.
- Re-run multi-ABI compile, ELF audit, and emulator instrumentation tests.
- Publish build and test artifacts.

### Phase 1 — Shared event contract

- Add event envelope types and JSON serialization tests.
- Add bounded in-memory collector and export to test artifacts.
- Add trace ID and parent event propagation.
- Add redaction tests.

### Phase 2 — Framework and Java crypto

- Add explicit wrappers in an owned sample app.
- Cover PackageInfo/SigningInfo API-level differences.
- Cover MessageDigest, Signature and X509Certificate operation metadata.
- Add known-good and known-bad synthetic fixtures.

### Phase 3 — APK and Native provenance

- Add read-only ZIP/APK Signing Block inspector.
- Add ELF build ID / ABI / load alignment inspection.
- Correlate file reads and JNI module identity with crypto events.
- Add parser fuzz tests and malformed APK fixtures.

### Phase 4 — Network adapters

- Add OkHttp first, then URLConnection, Cronet and gRPC adapters.
- Verify request/response event order and trace propagation.
- Assert that adapters do not mutate requests, responses, TLS decisions, or exceptions.

### Phase 5 — Server-side experiment

- Add a minimal owned test service and synthetic trust material.
- Record server-computed digest, certificate fingerprint and token validation result.
- Compare authoritative server state with client-reported final state.
- Add negative integration tests and export paired client/server evidence.

### Phase 6 — Compatibility and hardening

- Android API matrix and ABI matrix.
- 4 KB and 16 KB page-size runtime validation.
- Native sanitizers and parser fuzzing.
- Performance overhead and event-loss measurements.
- Security review of redaction and diagnostic isolation.

## 12. Acceptance criteria

- Diagnostics do not alter any verification input, return value, response, or business decision.
- Every event is versioned, bounded, and correlated or explicitly marked uncorrelated.
- MD5/SHA algorithms are identified without conflating digest and signature semantics.
- Framework, Java crypto, native crypto, APK provenance, network, and server events can be joined for a controlled test flow.
- Server-side verification records are independently generated and never inferred from client telemetry.
- CI proves compile/package, ELF properties, and emulator execution separately.
- Device-specific 16 KB runtime support is not claimed from ELF alignment alone.
- Missing visibility, permission restrictions, and unsupported APIs are reported as explicit gaps.

## 13. Current implementation status

- Existing Kotlin runtime snapshot and isolated JNI diagnostics are the foundation.
- The current diagnostics-only CI failure is a Gradle Prefab resolution issue: ByteHook has no compatible x86_64 Prefab library even though the diagnostics target does not link it.
- The build configuration is being changed so diagnostics-only mode disables Prefab and excludes the ByteHook dependency while normal builds retain the legacy dependency.
- The expanded CI must be rerun before claiming that x86_64, ELF audit, or emulator execution passes.
- Framework, crypto, APK, network, and server observers described above are architecture and implementation targets, not yet completed features.
