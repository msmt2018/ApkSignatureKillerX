# Native Runtime Audit — Phase 2

**Scope:** static source review of `killerx.c`, `seccomp_trap.c`, and `svc_killer.c` from `main`, plus isolated diagnostic JNI target on `feat/native-read-only-diagnostics`.

**Status:** source-only audit. No Gradle/NDK build, emulator run, or device test was performed. Findings are source-grounded review leads; runtime impact remains unverified.

## Scope and safety

This audit supports maintainability, memory safety, ABI compatibility, and read-only observability. It does not prescribe stronger process-wide interception, syscall rewriting, anti-termination, concealment, signature-result substitution, or third-party integrity bypass.

## Findings

### KX-N-001 — `/proc` line filtering writes a terminator at the end of the read buffer
**File:** `killerx.c`, `filter_lines()`

The routine computes `len` through newline or to the end of the read, then accesses `src[len]` to save and temporarily replace a byte. When the segment reaches the end of the n-byte buffer, this is a one-byte out-of-bounds read/write. This is relevant for final segments without newline and arbitrary short reads.

**Impact:** native memory-safety defect; can corrupt or read adjacent memory.
**Remediation direction:** retire mutating filter path; for an authorized diagnostic observer, parse bounded copies and preserve original bytes and syscall return values. Add boundary tests for zero-length, one-byte, newline-at-last-byte, and unterminated final segment.

### KX-N-002 — fd tracking table is bounded but has no close/reuse lifecycle
**File:** `killerx.c`, `track_proc_fd()`, `get_proc_fd_type()`

The fixed table caps insertion at 32 entries; entries are not removed when descriptors close, nor reconciled when an fd number is reused. Repeated opens can fill the table and stale classifications can attach to unrelated descriptors.

**Impact:** stale state, incorrect attribution, capacity exhaustion; runtime behavior not tested.
**Remediation direction:** diagnostic implementation should use explicit scoped ownership and close events, or avoid fd tracking by recording metadata at observation point. Do not patch libc close/read behavior to change target semantics.

### KX-N-003 — Filtering a read chunk assumes records align with read boundaries
**File:** `killerx.c`, `proxy_read()`, `filter_lines()`, `filter_environ()`, `filter_status()`

A single read may contain a partial line/entry or multiple records. Current filters process each returned chunk independently. They also shorten returned byte counts, changing consumer-visible data and offsets. This violates transparent read semantics and can yield malformed partial records.

**Impact:** consumer parsing failures and behavior alteration; exact effects depend on caller and chunking.
**Remediation direction:** do not mutate intercepted reads. Diagnostics should read its own proc snapshots with bounded parsing, without altering another caller's buffers or results.

### KX-N-004 — JNI diagnostic entry should explicitly consume receiver and validate output
**File:** `runtime_diagnostics.c`

The native method is registered by JNI name convention. Receiver is currently unused; JSON consists of numeric values and fixed compile-time ABI literals, limiting escaping risk. Bounded `snprintf` check is present.

**Impact:** no direct defect identified in reviewed snippet. Keep `(void) instance` to avoid compiler warnings; consider reporting errno separately for failed uname/sysconf and add JNI smoke tests across configured ABIs.

### KX-N-005 — Dynamic executable patching requires page-size and lifecycle validation
**File:** `svc_killer.c`

Source allocates trampoline pages, changes protections with `mprotect`, writes instructions, and clears instruction cache. Review shows literal 4096-byte page alignment in at least one path while project config advertises 16 KB linker alignment. Linker segment alignment does not establish runtime page-size correctness.

**Impact:** ABI/device compatibility and memory-protection risks; no device reproduction performed.
**Remediation direction:** do not extend patching behavior. Isolate/deactivate legacy subsystem and verify page-size assumptions using build-time ELF checks and test-device evidence. Audit mapping permissions and cleanup paths separately.

### KX-N-006 — Signal-handler path performs complex operations
**File:** `seccomp_trap.c`

SIGSYS handler invokes raw syscalls, reads caller-provided pointers, uses stack structures, and writes ucontext registers. Helper paths include memory copying and logging. Async-signal-safety and pointer validity are not established by static review.

**Impact:** signal-context correctness and process stability risks. No crash behavior validated.
**Remediation direction:** diagnostic instrumentation should record signal metadata through a minimal signal-safe channel or controlled test harness; do not expand handler-based syscall redirection.

## Validation checklist

- [ ] Android Gradle build for armeabi-v7a and arm64-v8a.
- [ ] JNI symbol loading/smoke test on each ABI.
- [ ] ELF program-header alignment validation for 4 KB and 16 KB page-size environments.
- [ ] ASan/HWASan-capable test build where available.
- [ ] Fuzz bounded proc-text parsers using split-record and end-of-buffer cases.
- [ ] Device testing on representative Android API levels.
- [ ] Record toolchain, device, ABI, API, logs, test artifact hashes.

## Recommended next engineering increment

Build out isolated diagnostics contract and tests (native result schema, explicit error codes, JNI smoke tests, bounded parser unit tests). Treat legacy interception sources as audit/deprecation target rather than enhancing them.