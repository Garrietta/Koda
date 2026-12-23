#!/bin/bash
# start_emulator.sh <device>: installs $IMAGE and starts it, for the build's car
# and phone modes. Returns once Android has booted.
set -e
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm4all.rules > /dev/null
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm
SDK="$ANDROID_HOME/cmdline-tools/latest/bin"
yes 2>/dev/null | "$SDK/sdkmanager" --install emulator platform-tools "$IMAGE" > /dev/null
mkdir -p "$ANDROID_AVD_HOME"
echo no | "$SDK/avdmanager" create avd --force -n rondo -k "$IMAGE" -d "$1"
nohup "$ANDROID_HOME/emulator/emulator" -avd rondo -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics \
  -gpu swiftshader_indirect -memory 5120 -cores 4 -partition-size 6000 > emulator.log 2>&1 &
export PATH="$ANDROID_HOME/platform-tools:$PATH"
for i in $(seq 1 50); do
  state=$(timeout 10 adb get-state 2>&1 || true)
  booted=$(timeout 10 adb shell getprop sys.boot_completed 2>/dev/null || true)
  [ "$booted" = 1 ] && break
  if [ $((i % 6)) = 0 ]; then echo "$i: $state"; tail -2 emulator.log; fi
  sleep 8
done
[ "$booted" = 1 ]
