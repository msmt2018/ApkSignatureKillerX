# Native Diagnostics Build Isolation

## Purpose

The native runtime diagnostics lane validates only the read-only JNI diagnostics
library and its Android instrumentation test APK. It must not load or link the
legacy `libkillerx` process-wide hook target as a prerequisite for this lane.

## Build modes

- Default Gradle build: `kxDiagnosticsOnly` is unset/false. CMake keeps
  `KX_BUILD_LEGACY_HOOKS=ON`, preserving the existing legacy target selection.
- Diagnostics CI build: pass `-PkxDiagnosticsOnly=true`. Gradle passes
  `-DKX_BUILD_LEGACY_HOOKS=OFF` to CMake and selects only `kxdiagnostics`.
- Diagnostics-only builds additionally include `x86_64` so the same JNI
  contract can execute on the x86_64 Android CI emulator. The normal ABI filters
  remain `armeabi-v7a` and `arm64-v8a`.

The diagnostics JNI implementation remains in `runtime_diagnostics.c` and is
built as `libkxdiagnostics.so`. Kotlin loads that library by name and does not
load `libkillerx.so`.

## Why isolation is required

The previous non-isolated CI attempt successfully linked `libkxdiagnostics.so`,
then failed while linking the unrelated legacy target for `armeabi-v7a`:

```
undefined symbol: kx_install_seccomp_redirect
referenced by killerx.c
```

This is recorded as a separate legacy native build defect. The diagnostics
workflow must not silently patch, stub, or otherwise alter the legacy syscall
interception implementation to get its own test lane green.

## Validation pipeline

The current workflow performs these checks:

1. Compile the Kotlin sources, isolated JNI library, and instrumentation APK.
2. Inspect every discovered `libkxdiagnostics.so` ELF header and LOAD segment.
3. Fail if a LOAD segment alignment is below 16 KB.
4. Stage native libraries and APK/AAR outputs as a retained workflow artifact.
5. Execute `:killerx:connectedDebugAndroidTest` on an API 35 x86_64 emulator.

The expanded pipeline was added after the initial diagnostics-only build passed.
Its first run is tracked at
https://github.com/msmt2018/ApkSignatureKillerX/actions/runs/48570691705 .
Do not report the expanded validation as passed until that run completes.

## Validation boundary

A successful emulator run proves the JNI contract works on that emulator image;
it does not prove behavior on every Android release or on 16 KB page-size
hardware. The ELF LOAD alignment audit is a static packaging check, not a
substitute for runtime testing on a 16 KB page-size device.

This lane also does **not** prove that the legacy `libkillerx` target builds or
that its process-wide hook behavior is safe.

## Remaining work

- Confirm the expanded CI run, its ELF audit, instrumentation result, and artifact.
- Add a real 16 KB page-size device/emulator validation run where supported.
- Keep the legacy native linker and memory-safety findings tracked independently.
