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

The diagnostics JNI implementation remains in `runtime_diagnostics.c` and is
built as `libkxdiagnostics.so`. Kotlin loads that library by name and does not
load `libkillerx.so`.

## Why isolation is required

The previous CI attempt successfully linked `libkxdiagnostics.so`, then failed
while linking the unrelated legacy target for `armeabi-v7a`:

```
undefined symbol: kx_install_seccomp_redirect
referenced by killerx.c
```

This is recorded as a separate legacy native build defect. The diagnostics
workflow must not silently patch, stub, or otherwise alter the legacy syscall
interception implementation to get its own test lane green.

## Validation boundary

A successful diagnostics-only CI run proves that:

1. Kotlin sources and the diagnostics JNI target compile for the configured ABIs.
2. The library and instrumentation test APK can be packaged.
3. The instrumentation test source compiles.

It does **not** prove that the instrumentation test ran on a device, that the
legacy `libkillerx` target builds, or that any runtime behavior is correct on
4 KB / 16 KB page-size devices. Those require separate device-backed jobs.

## Follow-up

- Keep the legacy linker failure visible in the native audit issue list.
- Add an emulator/device execution lane for the diagnostics instrumentation test.
- Inspect packaged ELF headers and LOAD segment alignment for each produced ABI.
- Do not interpret the 16 KB linker max-page-size flag as runtime proof of
  16 KB compatibility.
