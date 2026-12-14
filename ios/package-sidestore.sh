#!/bin/sh
set -eu

ios_dir=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd -P)
output_dir="$ios_dir/build"
mkdir -p "$output_dir"
work_dir=$(mktemp -d "$output_dir/.sidestore.XXXXXX")
trap 'rm -rf "$work_dir"' EXIT
trap 'exit 1' HUP INT TERM

archive_path="$work_dir/Qingji.xcarchive"
xcodebuild -quiet \
  -project "$ios_dir/Qingji.xcodeproj" \
  -scheme Qingji \
  -configuration Release \
  -destination 'generic/platform=iOS' \
  -derivedDataPath "$work_dir/DerivedData" \
  -archivePath "$archive_path" \
  CODE_SIGNING_ALLOWED=NO \
  archive

app_path="$archive_path/Products/Applications/Qingji.app"
plist="$app_path/Info.plist"
version=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' "$plist")
build=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleVersion' "$plist")
ipa_name="Qingji-$version-$build-sidestore.ipa"

mkdir "$work_dir/Payload"
mv "$app_path" "$work_dir/Payload/"
(cd "$work_dir" && /usr/bin/zip -qry "$ipa_name" Payload)
mv -f "$work_dir/$ipa_name" "$output_dir/$ipa_name"

printf '%s\n' "$output_dir/$ipa_name"
