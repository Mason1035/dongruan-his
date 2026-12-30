#!/usr/bin/env bash
# Read-only smoke check of a MySQL profile instance or its HTTPS endpoint.
set -euo pipefail
base="${1:-http://127.0.0.1:8092}"
base="${base%/}"
case "$base" in
  http://127.0.0.1:*|https://*) ;;
  *) echo '请使用本机 127.0.0.1 端口或服务器 HTTPS 根地址。' >&2; exit 2 ;;
esac
command -v curl >/dev/null
fail() { printf '未通过　%s\n' "$1" >&2; exit 1; }
fetch() { curl --noproxy '*' --fail --silent --show-error --max-time 12 "$base$1"; }
if [[ "$base" == https://* ]]; then
  for route in /patient /api/hello /api/board /api/openapi; do
    curl --noproxy '*' --silent --show-error --max-time 12 --dump-header - --output /dev/null "$base$route" |
      awk 'tolower($1) == "strict-transport-security:" {
        count++
        if (tolower($2) ~ /^max-age=31536000[;\r]?$/) valid++
      } END { exit !(count == 1 && valid == 1) }' || fail "请检查 $route 的 HSTS 响应头和有效期。"
  done
fi
hello="$(fetch /api/hello)"
[[ "$hello" == *'"application":"dongruan-his"'* && "$hello" == *'"version":"4.1.0"'* && "$hello" == *'"demo":false'* ]] || fail '请检查应用版本和配置，须为 4.1.0 且关闭内置演示密码。'
html="$(fetch /)"
[[ "$html" == *'东软云医疗'* && "$html" == *'/assets/'* ]] || fail '未检测到前端资源，请打包网页后重试。'
for entrance in patient workbench admin; do
  view="$(fetch "/$entrance")"
  [[ "$view" == *'东软云医疗'* && "$view" == *'/assets/'* ]] || fail "入口不可用 /$entrance"
done
plan="$(fetch /api/appointments/week)"
[[ "$plan" == *'"doctors":['* && "$plan" != *'"patientId"'* && "$plan" != *'"realName"'* ]] || fail '请检查公开排班接口。'
status="$(curl --noproxy '*' --silent --show-error --max-time 12 --write-out '%{http_code}' --output /dev/null "$base/api/board")"
[[ "$status" == 401 ]] || fail "工作台匿名请求预期 401，实际 ${status}。"
for endpoint in 'admin/directory' 'account/family' 'appointments/week?move=1' 'payments?day=2026-01-01' 'receipts?day=2026-01-01' 'movements' 'doctors/week' 'stock/1/batches' 'admin/template-drugs' 'templates' \
  'nursing' 'clinical/alerts' 'clinical/plans' 'clinical/amendments' 'admin/governance/monitor' \
  'admin/assistant/insights' 'admin/medicine-prices' 'stock/purchases' 'admin/assistant/documents' 'bulletins/sent'; do
  status="$(curl --noproxy '*' --silent --show-error --max-time 12 --write-out '%{http_code}' --output /dev/null "$base/api/$endpoint")"
  [[ "$status" == 401 ]] || fail "未登录访问 ${endpoint} 预期 401，实际 ${status}。"
done
status="$(curl --noproxy '*' --silent --show-error --max-time 12 --write-out '%{http_code}' --output /dev/null "$base/api/openapi")"
[[ "$status" == 404 || "$status" == 403 ]] || fail '请检查服务环境的接口文档配置。'
screen="$(fetch /api/screen)"
[[ "$screen" == *'"status":200'* && "$screen" != *'"realName"'* && "$screen" != *'"patientId"'* ]] || fail '请检查数据库连接和大屏字段。'
echo '通过　4.1.0 三端入口、号源、服务器模式、候诊大屏及工作台、支付记录、流水、批次、临床模板、分诊、医技提醒、随访、更正、公告、调价、采购验收、配置与周排班的登录限制。请再登录实际岗位核对业务。'
