#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
JAVA_BIN=java
if [[ -x /usr/libexec/java_home ]] && JDK_HOME="$(/usr/libexec/java_home -v 17 2>/dev/null)"; then
  JAVA_BIN="$JDK_HOME/bin/java"
elif [[ -x /opt/homebrew/opt/openjdk@17/bin/java ]]; then
  JAVA_BIN=/opt/homebrew/opt/openjdk@17/bin/java
elif [[ -n "${JAVA_HOME:-}" ]]; then
  JAVA_BIN="$JAVA_HOME/bin/java"
fi
if ! "$JAVA_BIN" -version 2>&1 | grep -Eq 'version "17([."]|$)'; then
  echo '请安装 JDK 17，再启动东软云医疗。'
  exit 1
fi
JAR=dongruan-his.jar
if [[ ! -f "$JAR" ]]; then JAR=../his-outpatient/target/dongruan-his.jar; fi
if [[ ! -f "$JAR" ]]; then echo '请将此脚本与 dongruan-his.jar 放在一起。'; exit 1; fi
PORT="${PORT:-8096}"
[[ "$PORT" =~ ^[1-9][0-9]{0,4}$ ]] && (( PORT <= 65535 )) || { echo '端口无效。'; exit 1; }
URL="http://127.0.0.1:$PORT"
probe() {
  curl --noproxy '*' -fsS --max-time 2 "$URL/api/hello" 2>/dev/null
}
healthy() {
  local info week
  info="$(probe)" || return 1
  [[ "$info" == *'"application":"dongruan-his"'* && "$info" == *'"version":"4.1.0"'* && "$info" == *'"demo":true'* ]] || return 1
  # The sample doctors and login accounts become visible in the same startup transaction.
  week="$(curl --noproxy '*' -fsS --max-time 4 "$URL/api/appointments/week" 2>/dev/null)" || return 1
  [[ "$week" == *'"doctors":[{'* ]]
}
launch_page() {
  printf '\n三端入口 %s/\n' "$URL"
  if [[ "$(uname -s)" == Darwin ]]; then open "$URL/" || true; fi
}
if healthy; then
  launch_page
  echo '本机版 4.1.0 已启动，关闭此窗口不会停止原进程。'
  exit 0
fi
if probe >/dev/null || lsof -nP -t -iTCP:"$PORT" -sTCP:LISTEN >/dev/null 2>&1; then
  echo "端口 $PORT 已有其他服务或旧版本。请先停止原服务，或设置不同的 PORT 启动。"
  exit 1
fi
"$JAVA_BIN" -Xmx512m -Duser.timezone=Asia/Shanghai -Dfile.encoding=UTF-8 -jar "$JAR" --spring.profiles.active=local --server.address=127.0.0.1 --server.port="$PORT" --his.sample=true &
pid=$!
stop_service(){ kill -TERM "$pid" 2>/dev/null || true; }
trap 'stop_service; exit 0' INT TERM HUP
for i in {1..45}; do
  if ! kill -0 "$pid" 2>/dev/null; then wait "$pid"; exit 1; fi
  if healthy; then launch_page; break; fi
  sleep 1
done
if ! healthy; then
  echo '服务尚未就绪，请检查上方提示。'
  stop_service
  exit 1
fi
echo '保留本窗口即可使用，按 Control+C 停止。仅供本机演示，重启将重新生成数据。'
wait "$pid"
