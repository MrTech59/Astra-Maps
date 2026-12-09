#!/usr/bin/env bash
#
# The Phase 2 offline acceptance gate, for CI (and anyone with a shell).
#
# Puts the device into airplane mode, proves the network stack actually went
# down and *stayed* down, then runs the instrumented suite with
# `astra.requireOffline=true` so OfflineTileServingTest fails rather than skips
# if a network is still up.
#
# Why a script file: reactivecircus/android-emulator-runner runs the `script:`
# input one line at a time through /usr/bin/sh, so a multi-line `for` loop in
# the workflow YAML arrives as a syntax error. Committing the gate as a single
# command also means a developer can run exactly what CI runs.
#
# Why wifi is disabled as well as airplane mode: on a freshly booted emulator
# the virtual wifi can come back a minute later, after airplane mode was set —
# observed on the API 35 CI image, not reproducible on a long-running local AVD.
# `cmd wifi set-wifi-enabled disabled` records a *persisted* off state, so the
# boot-time wifi restore cannot undo it. Airplane mode is still enabled because
# that is the condition the acceptance criterion names, and the test asserts the
# network really is gone either way.
#
# The radios are restored on exit, including on failure.
set -euo pipefail

SERIAL="${ANDROID_SERIAL:-}"
ADB=(adb)
if [ -n "$SERIAL" ]; then
    ADB=(adb -s "$SERIAL")
fi

adb_shell() {
    "${ADB[@]}" shell "$@" >/dev/null 2>&1 || true
}

radios_off() {
    adb_shell svc data disable
    if ! "${ADB[@]}" shell cmd wifi set-wifi-enabled disabled >/dev/null 2>&1; then
        adb_shell svc wifi disable
    fi
    adb_shell cmd connectivity airplane-mode enable
}

radios_on() {
    adb_shell cmd connectivity airplane-mode disable
    # Enabling wifi can be refused while the airplane-mode transition is still
    # in flight, so retry until the wifi service agrees it is on.
    for _ in $(seq 1 10); do
        if "${ADB[@]}" shell cmd wifi set-wifi-enabled enabled >/dev/null 2>&1 &&
            "${ADB[@]}" shell cmd wifi status 2>/dev/null | grep -q 'Wifi is enabled'; then
            break
        fi
        adb_shell svc wifi enable
        sleep 1
    done
    adb_shell svc data enable
}

device_is_offline() {
    "${ADB[@]}" shell dumpsys connectivity | grep -q 'Active default network: none'
}

trap radios_on EXIT

# The Phase 4 route smoke test needs the E10_N50 graph cell on the device, and
# the push must happen while the connection to the emulator still has a
# network — once airplane mode is on, nothing can pull the 119 MB across.
# Optional on a developer host: without fixtures/routing the suite runs with
# RouteSmokeTest skipped; CI always has the fixture (scripts/fetch-routing-fixture.sh).
FIXTURE_DIR="fixtures/routing"
if [ -d "$FIXTURE_DIR/segments" ]; then
    echo 'Pushing routing fixture...'
    adb_shell rm -rf /data/local/tmp/astra-routing
    "${ADB[@]}" shell mkdir -p /data/local/tmp/astra-routing/segments \
        /data/local/tmp/astra-routing/profiles
    # The cell is named the way BRouter 1.7.10 derives it at runtime
    # (W170_S40.rd5 = the 10-15E / 50-55N cell, "E10_N50" in the manifest).
    "${ADB[@]}" push "$FIXTURE_DIR"/segments/W170_S40.rd5 \
        /data/local/tmp/astra-routing/segments/ >/dev/null
    "${ADB[@]}" push "$FIXTURE_DIR"/profiles/lookups.dat "$FIXTURE_DIR"/profiles/trekking.brf \
        /data/local/tmp/astra-routing/profiles/ >/dev/null
    # adb-push'ed files can land 0600, unreadable by the app's uid.
    adb_shell chmod -R a+rX /data/local/tmp/astra-routing
fi

echo 'Disabling radios...'
radios_off

# Require the offline state to hold for a while, not just for one sample: the
# wifi stack on a just-booted emulator can re-enable itself after airplane mode
# is set. Re-assert the radios whenever the network reappears.
stable=0
for _ in $(seq 1 90); do
    if device_is_offline; then
        stable=$((stable + 1))
        if [ "$stable" -ge 12 ]; then
            break
        fi
    else
        stable=0
        radios_off
    fi
    sleep 1
done

state="$("${ADB[@]}" shell dumpsys connectivity | grep -m1 'Active default network' || true)"
case "$state" in
    *'Active default network: none'*) ;;
    *)
        echo "::error title=airplane mode::the device still has a network: ${state:-<no state>}"
        exit 1
        ;;
esac
echo "Device is offline: $state"

./gradlew --no-daemon :app:connectedDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.astra.requireOffline=true

# GlobeRenderTest records its mercator-vs-globe void-share measurement in the
# app's files dir, because test stdout only reaches the JUnit XML. Surface it
# in the job log so the Phase 7 evaluation record cites a console-visible line.
# Deliberately NOT the adb_shell helper: that one discards stdout.
"${ADB[@]}" shell run-as com.astramaps.app cat files/globe-measurement.txt || true
