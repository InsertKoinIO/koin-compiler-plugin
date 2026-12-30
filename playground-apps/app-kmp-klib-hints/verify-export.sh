#!/bin/bash
# #146 / #149: a hint signature must be declared by one KLIB only. Once a framework export()s a library, the Native
# linker binds every declaration of that KLIB, and a second KLIB declaring the same hint fails the link with
# "IrSimpleFunctionSymbolImpl is already bound". :app-export links two frameworks: RelayKit exports a module and the
# module that includes it (relayed componentscan_ / configuration_default hints, #146), DslKit two libraries with the
# same callsite, dsl_ and definition_function_ shapes (#149), one of them from iosMain.
# :lib-two-roots only compiles: a source set outside commonMain's hierarchy must not declare the KLIB marker twice.
# Usage: ./verify-export.sh <koinPluginVersion> [kotlinVersion]   -> PASS per task, or CLASH / FAILED / NOT RUN
set -u
cd "$(dirname "$0")"
PLUGIN=${1:?plugin version}; KOTLIN=${2:-2.4.20}
log=$(mktemp)
modules=":lib-export-core :lib-export-feature :lib-export-dsl-a :lib-export-dsl-b :app-export :lib-two-roots"
../../gradlew --no-configuration-cache -q -PkoinPluginVersion="$PLUGIN" -PkotlinVersion="$KOTLIN" $(for m in $modules; do printf '%s:clean ' "$m"; done) >/dev/null 2>&1
tasks=""
for f in Relay Dsl; do for t in IosSimulatorArm64 IosArm64; do tasks="$tasks :app-export:link${f}DebugFramework$t"; done; done
# Release too: with kotlin.incremental.native=true, Debug links from per-library caches and hides the clash.
for f in Relay Dsl; do tasks="$tasks :app-export:link${f}ReleaseFrameworkIosArm64"; done
tasks="$tasks :app-export:compileKotlinJvm :lib-two-roots:compileKotlinIosArm64"
# @ComponentScan on wasm needs Kotlin 2.4.0 (KT-82395): on 2.3.20 this task fails with every plugin version.
[ "$KOTLIN" = 2.3.20 ] || tasks="$tasks :app-export:compileDevelopmentExecutableKotlinWasmJs"
# --no-build-cache: a task restored from the cache did not run this compiler, and would print as PASS.
../../gradlew --no-configuration-cache --no-build-cache --console=plain --continue -PkoinPluginVersion="$PLUGIN" -PkotlinVersion="$KOTLIN" $tasks >"$log" 2>&1
status=0
for task in $tasks; do
    # A task line with no suffix is a task that ran; any suffix (FAILED, SKIPPED, UP-TO-DATE, FROM-CACHE) means the
    # compiler did not run it, and a missing line means Gradle never reached it.
    r=$(awk -v t="$task" '
        /^> Task / { cur = ($3 == t); if (cur) { outcome = ($4 == "" ? "RAN" : $4) } }
        cur && /is already bound/ { clash = 1 }
        END { if (clash) print "CLASH"; else if (outcome == "") print "NOT RUN"; else if (outcome == "RAN") print "PASS"; else print outcome }' "$log")
    printf "%-55s %s\n" "$task" "$r"
    [ "$r" = PASS ] || status=1
done
if [ $status -ne 0 ]; then echo "log: $log"; else rm -f "$log"; fi; exit $status
