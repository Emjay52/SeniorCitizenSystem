#!/bin/sh
# Backup:  DB_USER=senior_backup ./backup.sh backup            (prompts for password)
# Restore: DB_USER=root ./backup.sh restore file.sql.gz        (into an EMPTY database)
set -eu
DB=${DB_NAME:-senior_db}
case "${1:-}" in
  backup) umask 077; f="senior_$(date +%Y%m%d_%H%M%S).sql"
          mysqldump -u "$DB_USER" -p --single-transaction "$DB" > "$f"; gzip "$f"; echo "$f.gz";;
  restore) gunzip -c "$2" | mysql -u "$DB_USER" -p "$DB";;
  *) echo "usage: $0 backup | restore file.sql.gz"; exit 1;;
esac
