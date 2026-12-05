#!/bin/bash
set -euo pipefail
export BASE="$1"
export GH_REPO=aminmagamed738-cloud/graphite-vk
python3 - <<'PY'
import os,json,urllib.request,pathlib,hashlib,subprocess,re
m=json.load(open('tooling/release111.json'));out=pathlib.Path('release-assets');out.mkdir(exist_ok=True)
roots=list(pathlib.Path(os.environ.get('ANDROID_HOME','/usr/local/lib/android/sdk')).glob('build-tools/*/apksigner'));assert roots
for a in m['artifacts']:
 assert re.fullmatch(r'Graphite-1\.1\.1-[A-Za-z0-9_-]+\.apk',a['name'])
 dest=out/a['name']
 with urllib.request.urlopen(os.environ['BASE']+'/'+a['name'],timeout=90) as src,open(dest,'wb') as dst:
  count=0
  while b:=src.read(1048576):count+=len(b);assert count<100*1024*1024;dst.write(b)
 assert hashlib.sha256(dest.read_bytes()).hexdigest()==a['sha256']
 report=subprocess.check_output([str(sorted(roots)[-1]),'verify','--verbose','--print-certs',str(dest)],text=True)
 assert m['certificate_sha256'] in re.sub('[^0-9a-f]','',report.lower())
(out/'SHA256SUMS.txt').write_text(''.join(a['sha256']+'  '+a['name']+'\n' for a in m['artifacts']))
PY
git config user.name graphite-update-check-bot
git config user.email '41898282+github-actions[bot]@users.noreply.github.com'
git add app/build.gradle.kts app/src/main/java/com/wdtt/client/Graphite*.kt app/src/main/java/com/wdtt/client/MainActivity.kt app/src/main/java/com/wdtt/client/update/AppUpdate.kt app/src/test/java/com/wdtt/client/GraphiteReleasePolicyTest.kt tooling RELEASE-NOTES-1.1.1.md
git diff --cached --quiet || git commit -m 'Fix release selection, Android update permission and cached VPN startup'
git push "https://x-access-token:${GH_TOKEN}@github.com/${GITHUB_REPOSITORY}.git" HEAD:main
if ! gh release view v1.1.1 >/dev/null 2>&1; then gh release create v1.1.1 --draft --target main --title 'Graphite 1.1.1 — исправление обновлений' --notes-file RELEASE-NOTES-1.1.1.md; fi
gh release upload v1.1.1 release-assets/* --clobber
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
timeout 300 sdkmanager 'emulator' 'system-images;android-36;google_apis;x86_64' >/tmp/sdk111.log 2>&1
export ANDROID_USER_HOME="$HOME/.android"
export ANDROID_EMULATOR_HOME="$ANDROID_USER_HOME"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"
echo no | avdmanager create avd --force --name graphite111 --package 'system-images;android-36;google_apis;x86_64' --device pixel_2
sudo chmod 666 /dev/kvm
emulator -avd graphite111 -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 2048 -cores 2 >/tmp/emulator111.log 2>&1 &
timeout 120 adb wait-for-device
timeout 240 bash -c 'until [ "$(adb shell getprop sys.boot_completed | tr -d "\r")" = 1 ]; do sleep 3; done'
adb shell input keyevent 82
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
python3 tooling/graphite_update_smoke_111.py candidate release-assets/Graphite-1.1.1-universal.apk >/tmp/ui111.log 2>&1
gh release edit v1.1.1 --draft=false --prerelease=false --latest
curl -fL --retry 2 --max-time 120 https://github.com/aminmagamed738-cloud/graphite-vk/releases/download/v1.0.0/Graphite-1.0.0-universal.apk -o /tmp/Graphite-1.0.0.apk
printf '%s  %s\n' b4a3bfd058dc484dc044f631ceefc096c32e16957041676eba899cdc09b62b85 /tmp/Graphite-1.0.0.apk | sha256sum -c -
python3 tooling/graphite_update_smoke_111.py legacy /tmp/Graphite-1.0.0.apk >>/tmp/ui111.log 2>&1
adb emu kill || true
git add docs/qa/1.1.1
git diff --cached --quiet || git commit -m 'Verify Android 1.0.0 to 1.1.1 in-app update and role screens'
git push "https://x-access-token:${GH_TOKEN}@github.com/${GITHUB_REPOSITORY}.git" HEAD:main
