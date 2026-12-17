#!/usr/bin/env bash
set -euo pipefail
version=9-robolectric-4913185-2-i7
artifact=android-all-instrumented
dir="$HOME/.m2/repository/org/robolectric/$artifact/$version"
mkdir -p "$dir"
path="org/robolectric/$artifact/$version"
mirrors=(
  "https://maven-central.storage-download.googleapis.com/maven2/$path"
  "https://repo1.maven.org/maven2/$path"
  "https://repo.maven.apache.org/maven2/$path"
  "https://maven.aliyun.com/repository/central/$path"
)
for ext in pom jar; do
  name="$artifact-$version.$ext"
  if [ -s "$dir/$name" ] && [ -s "$dir/$name.sha512" ] &&
      (cd "$dir" && printf '%s  %s\n' "$(cat "$name.sha512")" "$name" | sha512sum -c -); then
    continue
  fi
  downloaded=false
  for base in "${mirrors[@]}"; do
    rm -f "$dir/$name.sha512.tmp" "$dir/$name.tmp"
    if curl --fail --location --retry 3 --retry-delay 2 --connect-timeout 20 --max-time 180 \
        -A "Winlator-Ludashi-CI/1.0" "$base/$name.sha512" -o "$dir/$name.sha512.tmp" &&
       curl --fail --location --retry 3 --retry-delay 2 --connect-timeout 20 --max-time 300 \
        -A "Winlator-Ludashi-CI/1.0" "$base/$name" -o "$dir/$name.tmp" &&
       (cd "$dir" && printf '%s  %s\n' "$(cat "$name.sha512.tmp")" "$name.tmp" | sha512sum -c -); then
      mv "$dir/$name.tmp" "$dir/$name"
      mv "$dir/$name.sha512.tmp" "$dir/$name.sha512"
      downloaded=true
      break
    fi
  done
  if [ "$downloaded" != true ]; then
    echo "::error::Failed to download $name from all Maven Central mirrors."
    exit 1
  fi
done
