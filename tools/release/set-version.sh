#!/bin/sh
# Change le numéro de version partout où il est écrit (APK, cœur, PC).
# Usage : tools/release/set-version.sh 0.5.0 [versionCode]
#   versionCode (entier de l'APK, toujours croissant) : par défaut, l'actuel + 1.
# Ensuite : section « ## [0.5.0] - AAAA-MM-JJ » dans CHANGELOG.md, commit, tag v0.5.0.
set -eu
cd "$(dirname "$0")/../.."

version="${1:?usage : $0 <version, ex. 0.5.0> [versionCode]}"
case "$version" in
    [0-9]*.[0-9]*.[0-9]*) ;;
    *) echo "version invalide : $version (attendu : X.Y.Z)" >&2; exit 2 ;;
esac

current_code=$(sed -n 's/^ *versionCode = \([0-9]*\)$/\1/p' androidApp/build.gradle.kts)
code="${2:-$((current_code + 1))}"
if [ "$code" -le "$current_code" ]; then
    echo "versionCode $code ≤ $current_code : Android refuserait la mise à jour" >&2
    exit 2
fi

sed -i "s/^\( *versionName = \)\"[^\"]*\"/\1\"$version\"/; s/^\( *versionCode = \)[0-9]*$/\1$code/" androidApp/build.gradle.kts
sed -i "s/^\( *const val NAME = \)\"[^\"]*\"/\1\"$version\"/" core/src/commonMain/kotlin/org/hydrogenoid/core/Version.kt
sed -i "s/^val appVersion = \"[^\"]*\"/val appVersion = \"$version\"/" desktopApp/build.gradle.kts

echo "Version $version (versionCode $code) écrite dans :"
grep -n "versionName\|versionCode" androidApp/build.gradle.kts | sed 's/^/  androidApp\/build.gradle.kts:/'
grep -n "const val NAME" core/src/commonMain/kotlin/org/hydrogenoid/core/Version.kt | sed 's/^/  core\/…\/Version.kt:/'
grep -n "^val appVersion" desktopApp/build.gradle.kts | sed 's/^/  desktopApp\/build.gradle.kts:/'
grep -q "^## \[$version\]" CHANGELOG.md || echo "À faire : renommer « ## [Non publié] » en « ## [$version] - $(date +%F) » dans CHANGELOG.md"
