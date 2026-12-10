# Low-Level Runtime Hook Audit & Safe Migration

> Repository: `msmt2018/ApkSignatureKillerX`  
> Branch: `main`  
> Status: Static source audit; runtime behavior is not yet independently verified  
> Scope: Kotlin runtime entry points, Framework interception, APK file redirection, network mutation, Native PLT/GOT and signal/syscall code

## 1. Executive summary

The current low-level implementation combines several distinct classes of behavior in one runtime:

- Framework object mutation through `PackageInfo.CREATOR`.
- APK file path redirection.
- Outbound request field replacement.
- Native PLT/GOT interception.
- Process-map filtering and file metadata substitution.
- Signal-handler replacement and crash suppression.
- Process termination interception.
- SVC instruction and seccomp-related handling.

These mechanisms do not form a passive observation layer. Several explicitly alter the state or data visible to the target process. The next engineering step must not be to expand their interception coverage. The safe migration is to separate read-only diagnostics from behavior-changing code, establish a reproducible baseline, and retire or isolate components that falsify application-visible state.

This document records source-backed findings and a migration checklist. It does not claim that runtime behavior has been reproduced on a device.

## 2. Source inventory reviewed

| File | Role observed in source | Audit status |
|---|---|---|
| `killerx/src/main/java/com/killerx/SignatureKillerX.kt` | Central install orchestrator | Reviewed |
| `killerx/src/main/java/com/killerx/PackageManagerHook.kt` | PackageInfo parcel creator replacement | Reviewed |
| `killerx/src/main/java/com/killerx/ApkRedirector.kt` | APK path discovery and redirect initialization | Reviewed |
| `killerx/src/main/java/com/killerx/NetworkSignatureInterceptor.kt` | Certificate/hash replacement in outbound data | Reviewed |
| `killerx/src/main/cpp/killerx.c` | Native PLT/GOT, maps, signal and process hooks | Partial source review; full function-by-function review remains |
| `killerx/src/main/cpp/killerx.h` | Shared Native state and SVC declarations | Reviewed |
| `killerx/src/main/cpp/seccomp_trap.c` | Seccomp/SIGSYS implementation | Not yet line-by-line reviewed |
| `killerx/src/main/cpp/svc_killer.c` | SVC scanning/patching and dispatch | Not yet line-by-line reviewed |
| `killerx/src/main/cpp/CMakeLists.txt` | Native build configuration | Reviewed |
| `killerx/build.gradle.kts` | Android/NDK/dependency configuration | Reviewed |

## 3. Kotlin entry-point findings

### 3.1 SignatureKillerX.install

Observed behavior:

- Reads the current package signature before initializing the other components.
- Calls PackageManager, APK redirection, optional device spoofing, digest, network, provider, probe, RASP, PairIP, Play Integrity and code-integrity components in sequence.
- Uses a single process-wide `installed` boolean.
- Sets `installed = true` after the sequence, without a structured result from each component.

Risks:

- A component can fail internally and return normally; the orchestrator then reports the global installation as complete.
- There is no per-component lifecycle state, capability declaration, failure category or rollback record.
- A single boolean cannot distinguish not-started, partially initialized, active, failed, degraded and stopped.
- Global installation state makes isolated testing and repeated lifecycle validation difficult.

Safe migration:

- Replace the implicit global success state with a diagnostic report containing component name, state, start/end timestamps, error category and evidence reference.
- Make the diagnostic path passive and explicit.
- Do not let a diagnostic component modify Framework return values, file contents, network payloads or process-control behavior.
- Keep any historical behavior-changing implementation out of the default runtime and document its retirement status.

### 3.2 PackageManagerHook

Observed behavior:

- Replaces the static `PackageInfo.CREATOR` with a wrapper.
- Rewrites the package's legacy signature array and SigningInfo fields.
- Uses HiddenApiBypass and reflection to access internal Framework state.
- Clears PackageManager and Parcel creator caches.

Risks:

- The creator is process-global rather than scoped to one query.
- Internal cache names and Parcel implementation details are not stable API contracts.
- The operation changes the data returned to application code, so observations made after installation are no longer observations of the platform result.
- Only the first element of some signer arrays is changed; multi-signer and rotation semantics cannot be assumed correct.
- Failure to replace the creator is logged and returned from, but the outer installer has no structured way to report this partial failure.

Safe migration:

- Remove this component from the passive observer path.
- Record public PackageManager query inputs and unmodified outputs in an owned test application.
- Preserve signer count, signing scheme metadata, API level and error state without rewriting values.
- Test multi-signer, signing-certificate history, split APK and API-level behavior using known test fixtures.

### 3.3 ApkRedirector

Observed behavior:

- Discovers the installed APK path by reading `/proc/self/maps`.
- Extracts a bundled `origin.apk` into private storage.
- Initializes Native PLT redirection and optionally a syscall trap.

Risks:

- The path subsequently read by the process may no longer identify the installed artifact.
- The extracted asset is accepted based on existence and non-zero length; the reviewed code does not establish a cryptographic identity check before use.
- The analysis tool can therefore create a mismatch between the installed APK identity and the bytes observed by later file consumers.
- Initialization failure is logged but not propagated as a structured result.

Safe migration:

- Treat the installed APK as immutable evidence.
- Record canonical path, file size, SHA-256, package/version metadata and signing certificate identity.
- If a test requires an alternate APK, install it as a separate explicit test fixture rather than transparently redirecting reads.
- Never silently substitute one APK's bytes for another in an analysis run.

### 3.4 NetworkSignatureInterceptor

Observed behavior:

- Computes certificate digest variants for MD5, SHA-1 and SHA-256.
- Stores Base64 certificate representations.
- Searches outbound string data for known certificate hashes or Base64 values and replaces matches.
- Contains reflective discovery code for OkHttp and URLConnection paths.

Risks:

- This is payload mutation, not passive network observation.
- Arbitrary string replacement can alter unrelated fields if their contents happen to match a stored token.
- UTF-8 conversion of arbitrary byte arrays can corrupt binary or non-UTF-8 request bodies.
- Replacing a certificate identity in a request breaks the data lineage between the installed signer, client-computed value and server-received value.
- The reviewed reflective OkHttp code resolves classes/methods but does not demonstrate a complete, reliable interceptor installation path.

Safe migration:

- Retire request mutation from the analysis runtime.
- In an owned DEMO, instrument the request-construction boundary before serialization and record field provenance, type, length and a redacted correlation digest.
- Record server receipt independently and compare the two event records.
- Never change request or response content in the observer.

## 4. Native runtime findings

### 4.1 killerx.c

The source comments and reviewed implementation identify these categories:

- open/openat-family PLT/GOT redirection.
- `/proc/self/maps` filtering.
- process termination interception.
- dynamic-library load interception.
- file metadata substitution.
- read filtering for tracked procfs descriptors.
- JNI registration monitoring.
- signal handler installation/reinstallation.
- existing APK file descriptor and memory-map manipulation.
- early initialization through a component factory.
- constructor-based auto initialization in preload/embedded modes.

These operations have broad process-wide effects and interact with runtime internals, packers, signal handlers, memory mappings and libc call semantics. They are not appropriate as the foundation of a trustworthy observer.

Safe migration priorities:

1. Remove mutation and concealment behavior from the observer build.
2. Keep Native diagnostics limited to explicit, owned-process instrumentation.
3. Preserve original errno, return-value and resource-lifecycle semantics in any diagnostic wrapper.
4. Record crashes and faults rather than suppressing them.
5. Avoid changing signal dispositions owned by the application or runtime.
6. Do not patch executable instructions or rewrite mapped APK pages in the observer path.
7. Make all diagnostic collection opt-in and bounded.

### 4.2 Shared global state

The header exposes shared mutable process state, including APK path pointers, redirect state, maps filter pointers/counts and RASP hook state.

Risks:

- Initialization ordering is implicit.
- Pointer ownership and lifetime are not represented in the type system.
- Cross-file mutable state complicates race analysis and teardown.
- A partially initialized pointer may be observed by callbacks or signal handlers.

Safe migration:

- Do not carry these globals into the diagnostic API.
- Use an explicit immutable diagnostic configuration object.
- Keep event transport separate from low-level callback context.
- Define ownership, lifetime and shutdown behavior for every Native resource.
- Use bounded event buffers and explicit overflow counters; never block critical runtime threads on report serialization.

### 4.3 seccomp_trap.c and svc_killer.c

These files are part of the current Native build, and the header describes SVC patching, syscall dispatch and seccomp redirect functions. Their complete source has not yet been audited line by line.

Required audit before any maintenance:

- Function and call-graph inventory.
- Architecture guards and ABI assumptions.
- Signal-safety review.
- Memory permission and instruction-cache assumptions.
- Thread synchronization and concurrent code execution review.
- Kernel/API-level compatibility review.
- Resource cleanup and process teardown review.
- Build-time and runtime feature isolation.

No new SVC patching, syscall redirection, seccomp bypass, anti-termination or concealment behavior is part of the safe migration scope. The intended replacement is documented diagnostics and controlled test fixtures.

## 5. Build configuration findings

Current `killerx/build.gradle.kts`:

- Android Library module.
- compileSdk 34.
- NDK 27.2.12479018.
- minSdk 21.
- ABI filters: armeabi-v7a and arm64-v8a.
- HiddenApiBypass dependency.
- ByteHook dependency.
- Prefab enabled.

Current CMake:

- Builds `killerx.c`, `seccomp_trap.c` and `svc_killer.c` into one shared library.
- Links ByteHook and Android log.
- Sets a 16 KB maximum page-size linker option.

Migration notes:

- Do not assume a linker page-size flag proves complete 16 KB page-size compatibility; validate ELF segments, APK packaging and device execution.
- Separate diagnostic Native code from historical behavior-changing code at the target/module boundary.
- Remove dependencies only after references and build variants have been inventoried.
- Define supported API/ABI combinations from actual CI/device evidence, not from ABI filters alone.

## 6. Proposed passive diagnostic architecture

```text
killerx/
  signature-model/
  apk-structure/
  apk-verification/
  runtime-diagnostics/
    framework/
    crypto/
    jni/
    native/
    network/
  evidence-store/
  correlation-engine/
  test-harness/
```

The runtime diagnostic layer should expose explicit events rather than global hooks:

- `ProcessSnapshotEvent`: process name, PID, UID (where permitted), API level, ABI and app build ID.
- `FrameworkQueryEvent`: public API name, query arguments with sensitive values removed, result metadata and error.
- `CryptoOperationEvent`: algorithm/provider, input length, source reference, output length and redacted digest.
- `NativeBoundaryEvent`: JNI method identifier, input/output lengths, duration and error category.
- `FileEvidenceEvent`: file identity, size, SHA-256, read status and canonical evidence reference.
- `NetworkRequestEvent`: request ID, method, host/path template, field metadata and source event references.
- `ServerReceiptEvent`: server-generated receipt ID, field metadata and verification result from the owned test backend.

Every event should carry schema version, event ID, trace ID, timestamp, process/thread context, outcome and evidence references.

## 7. Immediate implementation sequence

### L0 — Freeze and classify

- [ ] Record the exact base commit and build environment.
- [ ] Create a full inventory of Kotlin and Native entry points.
- [ ] Mark every component as passive observation, data mutation, process-state mutation, concealment, or test-only.
- [ ] Keep historical mutation components out of the default diagnostic path.
- [ ] Record all build and runtime dependencies.

### L1 — Make initialization truthful

- [ ] Replace the single `installed` boolean in the diagnostic architecture with per-component lifecycle states.
- [ ] Report partial initialization and failure explicitly.
- [ ] Add deterministic shutdown/cleanup for diagnostic resources.
- [ ] Ensure diagnostics do not suppress target errors or alter target return values.

### L2 — Establish immutable APK evidence

- [ ] Record installed APK identity and SHA-256.
- [ ] Record certificate fingerprints separately from file hashes.
- [ ] Compare observed APK metadata with `apksigner` output.
- [ ] Keep alternate test APKs as separate installed fixtures.

### L3 — Add owned-app diagnostic instrumentation

- [ ] Add explicit Framework and Crypto event adapters to the DEMO.
- [ ] Add JNI boundary and Native error diagnostics.
- [ ] Add request-construction instrumentation to the owned DEMO.
- [ ] Add server receipt events to the owned test backend.
- [ ] Verify request/response correlation without payload mutation.

### L4 — Audit and retire legacy Native behavior

- [ ] Review `killerx.c` function by function.
- [ ] Review `seccomp_trap.c` function by function.
- [ ] Review `svc_killer.c` function by function.
- [ ] Identify memory-safety, concurrency, signal-safety and ABI risks.
- [ ] Remove or isolate behavior-changing code from the observer build.
- [ ] Add regression tests for the passive diagnostic path.

## 8. Acceptance criteria

The first low-level upgrade is acceptable only when:

- The observer does not rewrite PackageManager results.
- The observer does not redirect APK reads to another artifact.
- The observer does not mutate outbound request or inbound response content.
- The observer does not hide its own mappings or suppress process termination.
- The observer does not patch executable instructions or alter syscall behavior.
- Every diagnostic component reports its own lifecycle and failure state.
- APK evidence is immutable and bound to SHA-256.
- Events can be correlated across Framework, Crypto, Native, Network and owned backend layers.
- Device/API/ABI test claims include reproducible evidence.
- Any unsupported platform behavior is reported as unsupported rather than silently treated as success.

## 9. Current audit limitations

This is a static audit based on the source files listed in Section 2. The complete Native source review, Android device execution, ABI matrix, performance measurements and DEMO end-to-end verification remain outstanding. In particular, `seccomp_trap.c` and `svc_killer.c` require a separate line-by-line safety review before any claim about their correctness or compatibility can be made.

## 10. Decision

The project should not deepen process-wide interception, anti-detection or request-rewriting behavior. The low-level engineering direction is to replace those side effects with explicit instrumentation in owned test applications, immutable APK evidence, Native/JNI diagnostics, and end-to-end event correlation. This preserves the ability to investigate Framework, Native and network paths while keeping the observed application behavior and server evidence truthful.
