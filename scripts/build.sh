#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ "$(uname -s)" == Darwin ]] && [[ -x /usr/libexec/java_home ]]; then
  if JDK17="$(/usr/libexec/java_home -v 17 2>/dev/null)"; then
    export JAVA_HOME="$JDK17"
  elif [[ -x /opt/homebrew/opt/openjdk@17/bin/java ]]; then
    export JAVA_HOME=/opt/homebrew/opt/openjdk@17
  fi
fi
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
java -version 2>&1 | grep -Eq 'version "17([."]|$)' || { echo '需要 JDK 17，请设置 JAVA_HOME'; exit 1; }
(
  cd web
  npm ci --no-audit --no-fund
  npm run build
)
mvn -B -ntp clean verify
printf '%s\n' '运行包位于 his-outpatient/target/dongruan-his.jar'
