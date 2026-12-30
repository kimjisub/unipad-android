# Wireless adb result tracking

`./gradlew checkUtpDeviceTracking --no-daemon --console=plain` checks the actual UTP
worker bundled with the project's Android Gradle plugin. Both modules' unit-test
tasks also run it. USB, mDNS, IPv4 and IPv6 serials must retain a successful result
under their original names, and a later success must not clear a recorded failure.

For a device check, export `ANDROID_SERIAL` for one connected device and copy the probe
into the app's test sources:

```bash
probe=app/src/androidTest/java/com/kimjisub/launchpad/UtpDeviceTrackingProbe.java
cp scripts/fixtures/utp-device-tracking/UtpDeviceTrackingProbe.java "$probe"
trap 'rm -f "$probe"' EXIT
bash scripts/ci-connected-tests.sh \
  com.kimjisub.launchpad.UtpDeviceTrackingProbe \
  com.kimjisub.design.ExampleInstrumentedTest
```

Require exit code 0, one result and one executed start per module, and no failures,
errors or skips. Save the result directory before running the negative control:

```bash
env 'ORG_GRADLE_PROJECT_android.testInstrumentationRunnerArguments.utpTrackingFail=true' \
  CI_RESULTS_DIR=.ci-results-failure \
  bash scripts/ci-connected-tests.sh com.kimjisub.launchpad.UtpDeviceTrackingProbe
```

The negative control must record `intentional device tracking failure` and exit
nonzero. Repeat the pair on a colon-containing serial and a colon-free serial.
Remove the temporary source after the checks; the fixture is outside normal test
discovery so routine runs never inject a failure.
