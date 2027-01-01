#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
src=apps/Controls/src/org/presto/controls
java com.sun.tools.javac.Main -d "$tmp" "$src/LightSetting.java" "$src/LightGoal.java" "$src/music/SleepTimer.java" "$src/music/Silence.java" tests/*.java
java -ea -cp "$tmp" org.presto.controls.LightSettingTest
java -ea -cp "$tmp" org.presto.controls.LightGoalTest
java -ea -cp "$tmp" org.presto.controls.music.SleepTimerTest
java -ea -cp "$tmp" org.presto.controls.music.SilenceTest
node tests/player.js
echo "Light settings, sleep timer and player bridge passed"
