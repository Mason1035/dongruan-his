#!/usr/bin/env bash
# Local MySQL socket, on demand. Verify only the newly created archive, never a supplied SQL file.
set -euo pipefail
umask 077
if [ "$#" -gt 1 ] || { [ "$#" -eq 1 ] && [ "$1" != --verify ]; }; then
  echo '用法  bash backup.sh [--verify]' >&2
  exit 2
fi
db=${HIS_DB_NAME:-dongruan_his}
dest=${HIS_BACKUP_DIR:-/var/backups/dongruan-his}
[[ "$db" =~ ^[A-Za-z0-9_]{1,64}$ && "$dest" == /* && ! -L "$dest" ]] || exit 2
for cmd in mysql mysqldump gzip flock; do command -v "$cmd" >/dev/null; done
mkdir -p -m 700 "$dest"
[[ -O "$dest" && "$(stat -c %a "$dest")" == 700 ]] || { echo '备份目录须由本账号持有，权限为 700。' >&2; exit 2; }
exec 9>"$dest/backup.lock"
flock -n 9 || { echo '另有备份进行中。' >&2; exit 1; }
args=(--protocol=socket --default-character-set=utf8mb4)
if [[ -n "${HIS_BACKUP_SOCKET:-}" ]];then args+=(--socket="$HIS_BACKUP_SOCKET"); fi
if [[ -n "${HIS_BACKUP_USER:-}" ]];then args+=(--user="$HIS_BACKUP_USER"); fi
sql(){ mysql "${args[@]}" -N -B "$@"; }
tables(){
  sql "$1" -e "SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE' ORDER BY table_name"
}
snapshot(){
  sql "$1" -e "SELECT (SELECT COUNT(*) FROM register),(SELECT COUNT(*) FROM care_order),
    (SELECT COUNT(*) FROM expense_records WHERE pay_state='SUCCESS'),
    (SELECT COALESCE(SUM(amount),0) FROM expense_records WHERE pay_state='SUCCESS'),
    (SELECT COALESCE(SUM(quantity),0) FROM drug_inventory),
    (SELECT COUNT(*) FROM staff_account),(SELECT COUNT(*) FROM rag_document)"
}
list=$(tables "$db")
before=$(snapshot "$db")
test -n "$list"
test "$(sql "$db" -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND (engine IS NULL OR engine<>'InnoDB')")" -eq 0 || { echo '存在非事务表或视图，请单独核对。' >&2; exit 1; }
tmp=$(mktemp "$dest/.dump.XXXXXXXX")
checkdb=
clean(){
  rm -f -- "$tmp"
  if [[ "$checkdb" =~ ^drhis_verify_[0-9]{14}_[0-9]+$ ]];then sql -e "DROP DATABASE \`$checkdb\`";fi
}
trap clean EXIT
trap 'exit 1' INT HUP TERM
mysqldump "${args[@]}" --default-character-set=utf8mb4 --set-gtid-purged=OFF --no-tablespaces \
  --single-transaction --quick --skip-lock-tables --skip-add-drop-table --hex-blob "$db" | gzip -3 > "$tmp"
gzip -t "$tmp"
total=$(printf '%s\n' "$list" | wc -l)
test "$(gzip -dc "$tmp"|grep -c '^CREATE TABLE ')" -eq "$total"
stamp=$(date +%Y%m%d%H%M%S)
archive="$dest/$db-$stamp-$$.sql.gz"
ln "$tmp" "$archive"
printf '已保存 %s 张表  %s\n' "$total" "$archive"
if [[ "${1:-}" == --verify ]];then
  # The name is generated here. DROP can only refer to the empty schema we just created.
  name=drhis_verify_${stamp}_$$
  sql -e "CREATE DATABASE \`$name\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
  checkdb=$name
  gzip -dc "$tmp" | sql --binary-mode "$checkdb"
  test "$(tables "$checkdb")" = "$list"
  restored=$(snapshot "$checkdb")
  after=$(snapshot "$db")
  if [[ "$before" != "$after" || "$after" != "$restored" ]];then
    echo '结构已恢复，但校验期间有业务变化或恢复值不一致。请在业务空闲时复核。' >&2
    exit 1
  fi
  printf '临时库恢复通过，已比对表名、挂号、医嘱、收退笔数与净额、库存总量、工号和知识文档。\n'
fi
