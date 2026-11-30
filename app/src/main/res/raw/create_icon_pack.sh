#!/bin/bash
set -euo pipefail
shopt -s nullglob
umask 077

fail() {
  printf 'Error: %s\n' "$*" >&2
  exit 1
}

signing_password=${GIP_KEYSTORE_PASS:-}
unset GIP_KEYSTORE_PASS
password_provided=false
if [[ -n $signing_password ]]; then password_provided=true; fi

pkg install -y aapt aapt2 apksigner unzip zip curl || fail 'Unable to install the Termux build tools.'
for tool in aapt2 aapt zipalign apksigner zip unzip curl; do
  command -v "$tool" >/dev/null || fail "Required Termux tool '$tool' is unavailable."
done

export_dir=$(pwd -P)
dir="$HOME/global_icon_pack"
mkdir -p -- "$dir"
android_jar="$dir/android-14.jar"
keystore=${GIP_KEYSTORE:-"$dir/icon_pack_signing.jks"}
[[ $keystore = /* ]] || keystore="$export_dir/$keystore"
key_alias=${GIP_KEY_ALIAS:-iconpack}

for source in res AndroidManifest.xml resIds.txt classes.dex; do
  [[ -e "$export_dir/$source" ]] || fail "Missing '$source'. Run the script in the exported folder."
done

work_dir=$(mktemp -d)
publish_dir=
key_dir=
password_tmp=
jar_tmp=
cleanup() {
  rm -rf -- "$work_dir"
  if [[ -n $publish_dir ]]; then rm -rf -- "$publish_dir"; fi
  if [[ -n $key_dir ]]; then rm -rf -- "$key_dir"; fi
  if [[ -n $password_tmp ]]; then rm -f -- "$password_tmp"; fi
  if [[ -n $jar_tmp ]]; then rm -f -- "$jar_tmp"; fi
}
trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

if [[ $keystore == "$dir/icon_pack_signing.jks" ]]; then
  password_file="$dir/icon_pack_signing.pass"
else
  path_hash=$(printf '%s' "$keystore" | sha256sum)
  password_file="$dir/icon_pack_signing_${path_hash%% *}.pass"
fi

if [[ ! -e $keystore ]]; then
  command -v keytool >/dev/null || fail "keytool is required to create '$keystore'. Install Termux OpenJDK."
  if [[ -z $signing_password && ! -e $password_file ]]; then
    password_tmp=$(mktemp "$dir/.signing-password.XXXXXXXX")
    od -An -v -N32 -tx1 /dev/urandom | tr -d '[:space:]' > "$password_tmp"
    printf '\n' >> "$password_tmp"
    chmod 600 -- "$password_tmp"
    mv -nT -- "$password_tmp" "$password_file"
  fi
fi

if [[ -z $signing_password ]]; then
  [[ -f $password_file ]] || fail "Set GIP_KEYSTORE_PASS to use '$keystore'."
  chmod 600 -- "$password_file"
  IFS= read -r signing_password < "$password_file" || true
fi
[[ -n $signing_password ]] || fail 'The keystore password is empty.'

if [[ ! -e $keystore ]]; then
  keystore_parent=$(dirname -- "$keystore")
  mkdir -p -- "$keystore_parent"
  key_dir=$(mktemp -d "$keystore_parent/.signing-key.XXXXXXXX")
  GIP_SIGNING_PASSWORD=$signing_password keytool -genkeypair -noprompt -storetype JKS -keystore "$key_dir/key.jks" \
    -alias "$key_alias" -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Global Icon Pack' \
    -storepass:env GIP_SIGNING_PASSWORD -keypass:env GIP_SIGNING_PASSWORD
  chmod 600 -- "$key_dir/key.jks"
  mv -nT -- "$key_dir/key.jks" "$keystore"
  if $password_provided; then
    printf 'Back up your signing key and its password securely: %s\n' "$keystore"
  else
    printf 'Back up your signing key and password file securely:\n%s\n%s\n' "$keystore" "$password_file"
  fi
fi
printf 'Keep using the same signing key for updates to the same package name.\n'
printf 'If a previous version of that package was signed with dummy.jks, uninstall it once before installing this build.\n'

# SDK 35 is affected by https://github.com/termux/termux-packages/issues/22667.
if [[ ! -s $android_jar ]]; then
  read -r -p "Download the Android SDK to $android_jar? (around 50MB) (y/n): " answer
  [[ $answer = [yY] ]] || exit 1
  printf 'Downloading Android SDK...\n'
  curl --fail --location -o "$work_dir/android.zip" https://dl.google.com/android/repository/platform-34-ext7_r03.zip
  jar_tmp=$(mktemp "$dir/.android-jar.XXXXXXXX")
  unzip -p "$work_dir/android.zip" 'android-*/android.jar' > "$jar_tmp"
  [[ -s $jar_tmp ]] || fail 'The downloaded Android platform is missing android.jar.'
  mv -T -- "$jar_tmp" "$android_jar"
fi

printf 'Compiling APK...\n'
cp -RL -- "$export_dir/res" "$export_dir/AndroidManifest.xml" "$export_dir/resIds.txt" "$export_dir/classes.dex" "$work_dir/"
cd "$work_dir"
mkdir compiled
for compiled_xml in res/drawable/*.compiledXML; do
  aapt2 compile "$compiled_xml" --source-path "${compiled_xml%.compiledXML}.xml" -o compiled/
  rm -- "$compiled_xml"
done
aapt2 compile --dir res/ -o compiled/
zip -r compiled.zip compiled/
aapt2 link compiled.zip -I "$android_jar" -o app.apk.unaligned --manifest AndroidManifest.xml --stable-ids resIds.txt
aapt add app.apk.unaligned classes.dex
zipalign -f -v -p 4 app.apk.unaligned app.apk
GIP_SIGNING_PASSWORD=$signing_password apksigner sign --ks "$keystore" --ks-key-alias "$key_alias" \
  --ks-pass env:GIP_SIGNING_PASSWORD --key-pass env:GIP_SIGNING_PASSWORD app.apk
unset signing_password

# Stage on the same filesystem so app.apk is replaced in a single rename after verification.
publish_dir=$(mktemp -d "$export_dir/.icon-pack-apk.XXXXXXXX")
cp -- app.apk "$publish_dir/app.apk"
zipalign -c -v 4 "$publish_dir/app.apk"
apksigner verify "$publish_dir/app.apk"
mv -T -- "$publish_dir/app.apk" "$export_dir/app.apk"
printf 'The icon pack was generated at %s/app.apk. Install it manually.\n' "$export_dir"
