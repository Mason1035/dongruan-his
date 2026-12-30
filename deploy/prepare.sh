#!/usr/bin/env bash
# Run locally on the server once. No system files or databases are changed.
set -euo pipefail
cd "$(dirname "$0")"
umask 077
if [[ -e private || -L private ]]; then
  echo '已存在 private，未改动原有配置。升级时请沿用服务器的环境文件。' >&2
  exit 1
fi
command -v openssl >/dev/null
resources=../his-outpatient/src/main/resources
if [[ -f schema.sql ]]; then
  ddl=(schema.sql upgrade-2.1.mysql.sql upgrade-2.1.1.mysql.sql upgrade-2.1.2.mysql.sql upgrade-3.0.mysql.sql upgrade-3.0.1.mysql.sql upgrade-3.0.2.mysql.sql upgrade-3.0.3.mysql.sql upgrade-3.0.4.mysql.sql upgrade-3.0.5.mysql.sql upgrade-3.0.6.mysql.sql upgrade-3.0.7.mysql.sql upgrade-3.0.8.mysql.sql upgrade-4.0.1.mysql.sql upgrade-4.0.2.mysql.sql upgrade-4.0.3.mysql.sql upgrade-4.0.4.mysql.sql upgrade-4.0.5.mysql.sql upgrade-4.0.6.mysql.sql upgrade-4.0.7.mysql.sql upgrade-4.1.0.mysql.sql upgrade-4.1.1.mysql.sql upgrade-4.1.2.mysql.sql upgrade-4.1.3.mysql.sql upgrade-4.1.4.mysql.sql)
else
  ddl=("$resources/schema.sql" "$resources/db/migration/V2_1__sessions_inventory_templates.sql" "$resources/db/migration/V2_1_1__shift_quotas.sql" "$resources/db/migration/V2_1_2__directory_state.sql" "$resources/db/migration/V3_0__booking.sql" "$resources/db/migration/V3_0_1__card.sql" "$resources/db/migration/V3_0_2__clinical.sql" "$resources/db/migration/V3_0_3__supply.sql" "$resources/db/migration/V3_0_4__reconciliation.sql" "$resources/db/migration/V3_0_5__assistant.sql" "$resources/db/migration/V3_0_6__patient_guides.sql" "$resources/db/migration/V3_0_7__waitlist_message.sql" "$resources/db/migration/V3_0_8__visit_intake.sql"
    "$resources/db/migration/V4_0_1__nursing.sql"
    "$resources/db/migration/V4_0_2__pharmacy.sql"
    "$resources/db/migration/V4_0_3__clinical.sql"
    "$resources/db/migration/V4_0_4__insights.sql"
    "$resources/db/migration/V4_0_5__patient_services.sql"
    "$resources/db/migration/V4_0_6__governance.sql"
    "$resources/db/migration/V4_0_7__journey.sql"
    "$resources/db/migration/V4_1_0__patient_identity.sql"
    "$resources/db/migration/V4_1_1__phone_reset.sql"
    "$resources/db/migration/V4_1_2__phone_devices.sql"
    "$resources/db/migration/V4_1_3__patient_login.sql"
    "$resources/db/migration/V4_1_4__window_verification.sql")
fi
for file in "${ddl[@]}"; do
  [[ -r "$file" ]] || { echo "缺少建库文件 $file" >&2; exit 1; }
done
mkdir private
db_secret="$(openssl rand -hex 24)"
{
  printf '%s\n' 'SPRING_PROFILES_ACTIVE=mysql' 'HIS_DB_HOST=127.0.0.1' 'HIS_DB_PORT=3306' \
    'HIS_DB_NAME=dongruan_his' 'HIS_DB_USER=dongruan' "HIS_DB_PASSWORD=$db_secret" \
    'HIS_INIT_MODE=never' 'HIS_SAMPLE=false' 'PORT=8092' 'SERVER_FORWARD_HEADERS_STRATEGY=native'
  for role in ADMIN M001 R001 N001 C001 C002 L001 T001 P001 D001 D002 D003 D004 D005 D006 D007 D008; do
    role_secret="$(openssl rand -hex 16)"
    printf 'HIS_%s_PASSWORD=%s\n' "$role" "$role_secret"
  done
  printf 'HIS_IDENTITY_KEY=%s\n' "$(openssl rand -hex 32)"
  printf 'HIS_RAG_MASTER_KEY=%s\n' "$(openssl rand -hex 32)"
  printf '%s\n' '# DEEPSEEK_API_KEY=' 'DEEPSEEK_MODEL=deepseek-flash'
} > private/server.env
{
  cat <<SQL
CREATE DATABASE dongruan_his CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'dongruan'@'127.0.0.1' IDENTIFIED BY '$db_secret';
GRANT SELECT, INSERT, UPDATE ON dongruan_his.* TO 'dongruan'@'127.0.0.1';
USE dongruan_his;
SET NAMES utf8mb4;
SET default_storage_engine=InnoDB;
SQL
  for file in "${ddl[@]}"; do cat "$file"; printf '\n'; done
  printf "GRANT DELETE ON dongruan_his.login_session TO 'dongruan'@'127.0.0.1';\n"
  printf "\nGRANT DELETE ON dongruan_his.family_grant TO 'dongruan'@'127.0.0.1';\n"
  printf "GRANT DELETE ON dongruan_his.hospital_setting TO 'dongruan'@'127.0.0.1';\n"
  for table_name in demo_phone visit_card_pass visit_note_draft rx_favorite; do
    printf "GRANT DELETE ON dongruan_his.%s TO 'dongruan'@'127.0.0.1';\n" "$table_name"
  done
} > private/initialize.sql
echo '已生成 private/server.env 和 private/initialize.sql，均含凭据，请妥善保管。'
echo '尚未连接数据库。首次导入前请确认目标库与专用账号均未使用。'
