#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
flutter create --no-pub --platforms=android --org com.axiom --android-language java --project-name camera "$tmp/camera"
if [ -d android ]; then echo 'Move existing generated android/ first'; exit 1; fi
cp -r "$tmp/camera/android" .
cp native/MainActivity.java android/app/src/main/java/com/axiom/camera/
cp native/icon.xml android/app/src/main/res/drawable/axiom.xml
mkdir -p android/app/src/main/cpp
cp native/{CMakeLists.txt,engine.hpp,film.cpp} android/app/src/main/cpp/
python3 - <<'PY'
from pathlib import Path
import re
p=Path('android/app/build.gradle.kts')
s=p.read_text()
s,n=re.subn(r'minSdk\s*=\s*[^\n]+','minSdk = 31',s)
assert n==1,s
s=re.sub(r'ndkVersion\s*=\s*[^\n]+','ndkVersion = "28.2.13676358"',s)
s=s.replace('android {','''android {
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }''',1)
p.write_text(s)
p=Path('android/app/src/main/AndroidManifest.xml')
s=p.read_text().replace("@mipmap/ic_launcher","@drawable/axiom").replace('<application','''<uses-permission android:name="android.permission.CAMERA"/>
    <uses-feature android:name="android.hardware.camera.any" android:required="true"/>
    <application''',1).replace('android:label="camera"','android:label="Axiom Cam"').replace('<activity','<activity android:screenOrientation="portrait"',1)
p.write_text(s)
PY
flutter pub get
