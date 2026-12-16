#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
download() {
  curl -fsSL --retry 3 "$1" -o "$work/$2"
  echo "$3  $work/$2" | shasum -a 256 -c -
}
download https://github.com/JetBrains/kotlin/releases/download/v2.0.20/kotlin-compiler-2.0.20.zip kotlin.zip 5f5d2a8ad6a718a002acd0775b67a9e27035872fdbd4b0791e3cb3ea00095931
download https://repo.maven.apache.org/maven2/com/tngtech/archunit/archunit/1.4.1/archunit-1.4.1.jar archunit.jar 6a92458c544308e42ca534cfcbdb6f1947ea4a9ca8717e087cd671d31f2d9b0c
download https://repo.maven.apache.org/maven2/org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.jar slf4j.jar 7b751d952061954d5abfed7181c1f645d336091b679891591d63329c622eb832
unzip -q "$work/kotlin.zip" -d "$work"
export PATH="$work/kotlinc/bin:$PATH"
export CHECK_CP="$work/check.jar:$work/kotlinc/lib/*:$work/archunit.jar:$work/slf4j.jar"
kotlinc tools/architecture/{harness,Verify.kt,RoleNames.kt,AggregateCommands.kt,RepositoryFlow.kt,HandlerRules.kt,BusRules.kt} -cp "$work/archunit.jar:$work/kotlinc/lib/kotlin-compiler.jar" -include-runtime -d "$work/check.jar"
bash tools/architecture/test.sh
if [[ ! -f backend/gradlew || ! -d backend/src/main/kotlin ]]; then
  echo 'backend/gradlew 및 backend/src/main/kotlin 경로를 확인하세요.' >&2
  exit 1
fi
(cd backend && bash gradlew --no-daemon clean classes)
classes=(backend/build/classes/kotlin/main)
if [[ -d backend/build/classes/java/main ]]; then classes+=(backend/build/classes/java/main); fi
java -cp "$CHECK_CP" VerifyKt backend "${classes[@]}"
