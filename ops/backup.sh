#!/usr/bin/env bash
# One service-owned database per encrypted artifact. No plaintext temporary files.
set -euo pipefail
umask 077
: "${MYSQL_BACKUP_CNF:?private client option file required}" "${BACKUP_RECIPIENT:?full GPG fingerprint required}" "${BACKUP_DIR:?private backup directory required}"
[[ "$BACKUP_RECIPIENT" =~ ^[A-F0-9]{40}$ ]]
[[ -f $MYSQL_BACKUP_CNF && ! -L $MYSQL_BACKUP_CNF && -O $MYSQL_BACKUP_CNF && $(stat -c %a "$MYSQL_BACKUP_CNF") == 600 ]]
[[ -d $BACKUP_DIR && ! -L $BACKUP_DIR && -O $BACKUP_DIR && $(stat -c %a "$BACKUP_DIR") == 700 ]]
case "${1:-}" in
identity|civic|commerce|ecomate|carbon|rewards|community|notifications|analytics) db="ecotrack_$1" ;;
*) exit 64 ;;
esac
dest=$(mktemp -d "$BACKUP_DIR/$db-$(date -u +%Y%m%dT%H%M%SZ)-XXXXXXXX")
mysqldump --defaults-extra-file="$MYSQL_BACKUP_CNF" --ssl-mode=VERIFY_IDENTITY --single-transaction --skip-lock-tables --no-tablespaces --set-gtid-purged=OFF --quick --hex-blob --skip-add-drop-table "$db" |
 gpg --batch --encrypt --recipient "$BACKUP_RECIPIENT" --output "$dest/snapshot.partial"
mv "$dest/snapshot.partial" "$dest/snapshot.gpg"
(cd "$dest" && sha256sum snapshot.gpg > SHA256SUMS)
