# Defensive Reliability Review: APK Signature and Integrity Controls

**Repository:** `msmt2018/ApkSignatureKillerX`  
**Review target:** `main` plus the diagnostic work in `feat/native-diagnostics-error-contract`  
**Review type:** source-level defensive assessment; not a device certification or a claim that every Android release was tested.

## 1. Executive conclusion

The current project is a collection of in-process signature-result substitution and file-observation interception experiments. It is not a universal APK-signature verification bypass, and it is not a complete implementation of Android's package verification stack.

The most important distinction is between:

1. **The Android installation trust decision** — performed by the platform Package Manager against the APK's signing schemes.
2. **Application self-checks** — app code that reads package metadata, certificate bytes, files, digests, or runtime state.
3. **Remote trust decisions** — a backend independently validating signed Play Integrity tokens, request binding, account/licensing state, and business authorization.

Changing what an app-local API returns does not change the signing identity of the installed package, the platform's install-time verification, or a separately verified server-side verdict.

This review intentionally does not propose ways to make the project's signature substitution, anti-detection, RASP suppression, syscall redirection, or network rewriting more effective. Upgrade work should move toward read-only measurement, controlled test fixtures, and server-verifiable evidence.

## 2. External reference baseline

### Android platform

- APK v1 is JAR-based and protects entry contents through the manifest and digest chain.
- APK v2 treats the APK as a whole-file object and verifies the APK Signing Block structure, signer signature, algorithm list, content digest, and certificate/public-key consistency.
- APK v3 adds SDK-range information and proof-of-rotation data.
- APK v4 uses a separate `.idsig` file and a Merkle-tree representation; it complements v2 or v3 rather than replacing them.
- Android's Package Manager verifies APK signatures at installation. Android app signing is not a public CA certificate-validation system; the certificate establishes app identity and signer continuity.

Primary sources:
- https://source.android.com/docs/security/features/apksigning
- https://source.android.com/docs/security/features/apksigning/v2
- https://source.android.com/docs/security/features/apksigning/v3
- https://source.android.com/docs/security/features/apksigning/v4
- https://developer.android.com/reference/android/content/pm/SigningInfo

### Play Integrity

Google documents that the backend must decode and validate the integrity token and evaluate request details, app recognition, licensing, and device integrity. Standard requests support request binding via `requestHash`; classic requests use a nonce. Google recommends checking verdicts close to the protected action, avoiding verdict caching, and using tiered server-side enforcement rather than treating one signal as a complete anti-abuse strategy.

Primary sources:
- https://developer.android.com/google/play/integrity/overview
- https://developer.android.com/google/play/integrity/verdicts

### OWASP mobile resilience

OWASP MASVS-RESILIENCE covers platform integrity, anti-tampering, anti-static-analysis, and anti-dynamic-analysis controls. OWASP explicitly treats resilience as defense in depth, not a replacement for sound cryptography and server-side validation.

Primary sources:
- https://mas.owasp.org/MASVS/11-MASVS-RESILIENCE/
- https://mas.owasp.org/MASTG/0x05a-Platform-Overview/

### Repackaging research

A 2026 review in *Cyber Security and Applications* surveys Android repackaging detection based on code and resource similarity, datasets, and evaluation metrics. This reinforces that certificate checks alone do not exhaust repackaging detection.

Source:
- https://doi.org/10.1016/j.csa.2026.100124

## 3. Source-to-defense comparison

| Area | Evidence in reviewed source | Reliability assessment | Defensive implication |
|---|---|---|---|
| PackageManager metadata | `PackageManagerHook.kt` replaces `PackageInfo.CREATOR` and edits signer fields | Depends on hidden implementation details and Parcel unmarshalling paths; not equivalent to changing platform package state | Treat app-local metadata as untrusted; compare with independent platform and server evidence |
| Signer history | Hook edits current signer and a history array, while demo reads legacy `GET_SIGNATURES` and a certificate check | Does not demonstrate complete coverage of multiple signers, rotation semantics, public keys, scheme version, or all API levels | Add read-only test coverage for `SigningInfo` semantics and rotation fixtures |
| Digest APIs | `MessageDigestHook.kt` contains digest replacement helper methods, but the inspected provider/SPI setup does not install a functioning provider replacement; the SPI path only accesses a field | No evidence in the reviewed call path that all Java digest operations are intercepted | Do not claim MD5/SHA coverage from helper methods or comments; build a test matrix that records real provider results |
| APK file path | `ApkRedirector.kt` invokes a native PLT redirect and optionally a syscall trap | Covers selected process-local access paths only; does not establish equivalence with Package Manager's install-time verification | Independently inspect the installed APK and compare it with build provenance |
| APK Signing Block | Study notes discuss v2/v3 block parsing, but the reviewed runtime diagnostics are not a complete v2/v3/v4 verifier | No evidence of complete structural and cryptographic verification for all schemes | Add read-only scheme identification and parser test fixtures; delegate authoritative verification to platform tools |
| Native interception | `killerx.c`, `seccomp_trap.c`, and `svc_killer.c` include process-wide interception, procfs filtering, syscall handling, and executable-memory modification | High compatibility and stability risk; architecture- and OS-version-sensitive; static source presence is not runtime proof | Keep these paths out of the diagnostics trust boundary; test diagnostics without loading the legacy library |
| Network fields | `NetworkSignatureInterceptor.kt` targets selected HTTP client paths and string-based certificate-hash substitution | Does not demonstrate complete coverage of Cronet, gRPC, arbitrary binary payloads, TLS policy, or server-side verification | Use client adapters for observation only; backend computes and verifies its own evidence |
| Play Integrity | `PlayIntegrityProbe.kt` requests a token, but the inspected implementation emits the raw token in Logcat chunks | Critical credential-like telemetry exposure; local receipt is not a verified verdict | Remove raw token logging; deliver tokens only to an authenticated owned backend over TLS |
| Server validation | `host/decode_integrity.sh` calls the Google decode endpoint and prints JSON | A manual decode helper is not a complete application authorization service; no policy assertion, replay store, or business decision is shown | Implement a real backend that validates request binding, package/certificate identity, timestamp, replay, and action authorization |
| CI coverage | The new diagnostics lane disables legacy hooks and builds `kxdiagnostics` | Useful for the isolated diagnostic library, but does not compile or validate the full legacy interception library | Report diagnostics CI and legacy-library status separately |

## 4. Concrete source findings

### 4.1 Critical: raw Play Integrity token is written to Logcat

File: `app/src/main/java/com/killerx/demo/PlayIntegrityProbe.kt`

The current implementation splits the complete token into chunks and writes every chunk to Logcat. A Play Integrity token is intended for backend processing. Logging it creates unnecessary exposure to local diagnostics collection, bug reports, test artifacts, and other logging pipelines.

Required change:
- Never write the token or token fragments to Logcat.
- Provide an explicit token handoff callback for an owned backend transport.
- If no backend transport is configured, report only “token acquired; server verification not configured”.
- Do not call a locally received token a successful integrity verdict.
- Do not persist or cache the raw token.

### 4.2 High: demo uses legacy signature access and MD5 as its display comparator

File: `app/src/main/java/com/killerx/demo/MainActivity.kt`

The demo uses `GET_SIGNATURES` and an MD5 display comparison. This is useful only as a legacy compatibility probe. It does not establish the modern signer identity or prove the complete APK verification chain.

Required change:
- Label MD5 strictly as a legacy diagnostic fingerprint, not a trust decision.
- Add read-only tests for `SigningInfo.getSchemeVersion()`, `hasMultipleSigners()`, `getApkContentsSigners()`, and `getSigningCertificateHistory()`.
- Use SHA-256 certificate fingerprints for modern reporting.
- Test single-signer, multiple-signer, and proof-of-rotation fixtures.
- Keep the result as observation; do not mutate the values returned by Android APIs.

### 4.3 High: digest-hook comments overstate implementation

File: `killerx/src/main/java/com/killerx/MessageDigestHook.kt`

The inspected provider/SPI path does not show a complete active interception implementation. The `hookSpi` function obtains an implementation field and marks it accessible, but does not install a replacement. The replacement helper methods alone do not prove that digest outputs are changed at runtime.

Required change:
- Remove “all MD5/SHA algorithms are hooked” claims unless backed by reproducible tests.
- Replace claims with an explicit capability matrix: observed, not observed, unavailable, or not tested.
- For the defensive test harness, record algorithm/provider/input length/output length and the unmodified provider result.

### 4.4 High: client-side network rewriting is not server-side verification

File: `killerx/src/main/java/com/killerx/NetworkSignatureInterceptor.kt`

The code describes rewriting certificate hashes in selected outbound data. That cannot establish what the server actually received, validated, or authorized. It also does not demonstrate coverage of every networking stack or binary request format.

Required change:
- Do not expand request/response rewriting.
- Convert network instrumentation to metadata-only observation in owned test clients.
- Have the server independently compute request digests, validate TLS peer identity and token claims, and record the authorization decision.
- Compare server evidence with a separately labeled client-reported result.

### 4.5 High: process-wide native mutation is not a reliable trust boundary

Files: `killerx/src/main/cpp/killerx.c`, `seccomp_trap.c`, `svc_killer.c`

The source contains broad process-level interception and procfs filtering, syscall traps, and executable-memory modification. These are sensitive to ABI, kernel, linker, Android release, memory-page size, signal behavior, and application runtime composition. Their presence in source does not establish stable behavior on current Android versions.

Required change:
- Keep `kxdiagnostics` isolated from `libkillerx`.
- Do not use filtered procfs output as integrity evidence.
- Add read-only diagnostics for process maps, loaded ELF identity, and syscall/runtime capability availability without altering the observed process.
- Report unsupported paths explicitly; do not suppress a failed observation.

### 4.6 Medium: documentation and implementation must be reconciled

The study document describes filesystem bind-mount behavior as a design layer, while the inspected `ApkRedirector.install` path calls the native PLT redirect and optional syscall trap. The source path reviewed does not establish that the documented bind-mount mode is implemented.

Required change:
- Mark design-only capabilities as planned, not implemented.
- For every claimed feature, link a source entry point, a test, and a device/API result.
- Distinguish source presence, successful compilation, emulator execution, and real-device validation.

## 5. Detection and defense coverage matrix

| Defense family | What it establishes | What it does not establish alone | Project test requirement |
|---|---|---|---|
| Platform APK verification | Install-time signer and APK content integrity according to supported scheme | Backend entitlement or runtime process integrity | Install genuine and intentionally malformed test fixtures; capture Package Manager outcome |
| v1 JAR verification | Entry digest/signature chain | Full ZIP metadata integrity | Manifest, SF, CMS, entry-digest fixtures |
| v2/v3 | Whole-file integrity, signer identity, and rotation metadata | Device trust or server authorization | Valid/invalid block, signer, algorithm-list, and rotation fixtures |
| v4 | Streaming/Merkle integrity with companion v2/v3 | Standalone replacement for v2/v3 | APK + idsig pairing and mismatch fixtures |
| SigningInfo | Platform-reported current signer/history semantics | Proof that app-local code has not been manipulated | API 28+ tests for single/multiple signers and rotation |
| Play Integrity | Google-issued app/device/account/request signals | Complete business authorization | Backend decode, request binding, replay rejection, tiered policy |
| App self-integrity / RASP | Runtime evidence and tamper signals | A cryptographic trust root when evaluated only inside the same process | Controlled tamper fixtures; server correlation |
| Repackaging similarity | Code/resource lineage and similarity evidence | Definitive signer identity by itself | Baseline-vs-repackaged corpus and false-positive evaluation |
| Network/TLS | Transport peer and request/response context | Correct application authorization unless backend enforces it | Owned endpoint, server-computed digest, token and certificate validation |

## 6. Targeted upgrade plan

### Phase A — Remove unsafe telemetry exposure

1. Stop logging raw Play Integrity tokens.
2. Add an explicit token handoff interface for an owned backend.
3. Mark client-only token acquisition as “unverified” until server response.
4. Remove any claim that a client-side value is a server verdict.

### Phase B — Build a read-only signature evidence module

Create a separate module/package with:
- `SigningEvidence`: scheme version, signer count, SHA-256 certificate fingerprints, rotation-history count.
- `ApkStructureEvidence`: ZIP EOCD consistency, Signing Block boundaries, recognized v2/v3 IDs, v4 idsig presence and structural status.
- `CryptoOperationEvidence`: algorithm/provider, input/output lengths, duration, result category.
- `NativeModuleEvidence`: ELF class, ABI, build ID, load mapping and page alignment.
- `EvidenceStatus`: verified-by-platform, independently-verified, observed-only, partial, unavailable, failed.

The module must never modify package metadata, APK bytes, digest results, cryptographic results, or network payloads.

### Phase C — Build a real server verification harness

Implement a test backend that:
- Accepts a one-time server challenge and the Play Integrity token.
- Calls Google's decode endpoint from the server.
- Verifies request package binding, request hash/nonce, app recognition, certificate digest, licensing and relevant device verdicts.
- Rejects replayed or expired challenges.
- Records server-computed SHA-256 request-body digests and TLS peer certificate fingerprints.
- Separates authoritative server decisions from client-reported application state.

### Phase D — Add test corpus and matrix

Required fixtures:
- v1-only compatibility APK.
- v2 APK.
- v3 APK with rotation history.
- v4 APK with matching and mismatched idsig.
- Multiple-signer package.
- Unsupported/legacy digest algorithm fixture.
- Modified APK, malformed Signing Block and truncated ZIP fixtures.
- Valid, expired, wrong-audience, replayed and malformed integrity-token test cases.

Test dimensions:
- Android API levels and OEM variants.
- arm64-v8a, armeabi-v7a, x86_64 where supported.
- 4 KB and 16 KB page-size environments.
- Play-enabled certified device, AOSP emulator, and unsupported/no-Play environment.

### Phase E — CI and evidence discipline

Every result must be labeled independently:
- static source audit;
- JVM/unit test;
- native compile/link;
- APK install test;
- emulator instrumentation;
- real-device test;
- server integration test.

A successful diagnostics-only build must never be reported as proof that legacy interception code works, that an app passes integrity checks, or that a real device is protected.

## 7. Priority and acceptance

| Priority | Work item | Acceptance |
|---|---|---|
| P0 | Remove Play Integrity token logging | No token or token fragment appears in Logcat or CI artifacts |
| P0 | Keep diagnostics independent | Loading diagnostics does not load or initialize the legacy mutation library |
| P1 | SigningInfo and certificate evidence | Tests cover scheme version, multiple signers, and rotation history |
| P1 | APK v1-v4 structural corpus | Parser reports valid/invalid/unsupported distinctly and never rewrites files |
| P1 | Server verification harness | Replay, request binding, app recognition and authorization are server-enforced |
| P2 | Crypto and network evidence adapters | Metadata-only, bounded, redacted, no mutation |
| P2 | Native compatibility matrix | Per-ABI/per-API evidence with explicit unsupported states |

## 8. Review limitations

This review is based on the source files and documentation available in the repository at the reviewed refs. It does not claim that every device, Android release, third-party RASP product, OEM package manager, or network stack was dynamically tested. The legacy native interception target was not part of the isolated diagnostics-only CI lane. No universal “can defeat all detection” or “cannot be detected” claim is technically supportable.


## 9. Community research supplement (2026-12-10)

Public Chinese-language reverse-engineering discussions were reviewed as additional field evidence. These posts are useful as adversarial test-design inputs, not as proof that any technique is universal or reliable. Operational bypass instructions are intentionally not reproduced here.

Reviewed discussions:

- 看雪, **写一个简单的签名检测** (2025-08-26): describes a defensive detector that compares PackageManager signer metadata, certificate fingerprints/public keys, APK archive structure, selected runtime file evidence, and package identity. The useful project takeaway is that a signature check should be evaluated across independent evidence sources rather than as one string comparison. https://bbs.kanxue.com/thread-288235.htm
- 看雪, **Android风险环境检测 —— 签名校验** (2026): discusses Java-level package metadata, IPC/Parcelable observations, native-side checks, APK file identity, and runtime environment signals. This supports adding coverage labels for Java, IPC, file-descriptor metadata, and native observations; it does not establish that any single signal is authoritative. https://bbs.kanxue.com/thread-291252.htm
- 看雪, **libmsaoaidsec.so 检测体系分析** (2026): describes a commercial protection library's multi-stage runtime and APK-path/signature checks. The useful takeaway is that checks may be distributed across startup and background work, so a one-time UI probe cannot establish complete runtime coverage. https://bbs.kanxue.com/thread-291377.htm
- 看雪, **某论坛类软件的 Frida 检测分析** (2026): discusses multiple runtime-environment signals and process behavior. It is evidence that RASP assessments need to record the detector family and observation point, not just a single pass/fail flag. https://bbs.kanxue.com/thread-292796.htm
- 看雪, **某对 AI 登录 sign 分析** (2026): illustrates that application request-signing logic may reside in native code and may be separate from APK certificate identity. The project should keep APK signer evidence, request-signing behavior, and server authorization as separate categories. https://bbs.kanxue.com/thread-293318.htm

### Added test dimensions

| Dimension | Evidence to collect | Interpretation limit |
|---|---|---|
| Package metadata | API level, SigningInfo scheme, current signer fingerprints, signer history, multiple-signer state | App-process observations are not an independent trust root |
| IPC / Parcelable | Whether package metadata was obtained locally or through a Binder/IPC path; result consistency in an owned test app | Do not infer platform-wide coverage from one call path |
| APK and file identity | Canonical path, file size, inode/device metadata where available, APK SHA-256, ZIP consistency | File identity alone does not prove signing validity |
| Native observation | Loaded module inventory, ELF build IDs, ABI, mapping permissions, capture errors | Maps and module lists are environment-dependent and can be incomplete |
| RASP timing | Startup, delayed/background, activity transition, and sensitive-action checkpoints | A single launch-time sample is insufficient |
| Request signing | Algorithm/provider metadata and server-computed request digest in an owned endpoint | Request signatures are not APK signing certificates |
| Server decision | Decoded integrity verdict, request binding, challenge freshness, replay outcome, policy decision | Client-reported status must never override the server decision |

### Source reliability note

Community posts are practitioner reports and may contain incomplete context, version-specific observations, or unverified claims. They are treated as hypothesis generators. Each derived test must be independently implemented in a controlled app and recorded with Android API level, ABI, build fingerprint, test fixture, expected result, observed result, and reproducibility status.
