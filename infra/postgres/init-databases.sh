#!/bin/bash
# Creates one database and one owner role per service (database-per-service pattern).
# Services cannot read each other's tables: each role owns only its own database.
# Runs once, when the Postgres data volume is first initialised.
set -euo pipefail

create_db() {
  local db="$1" user="$2" password="$3"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
    -v db="$db" -v usr="$user" -v pwd="$password" <<'SQL'
CREATE ROLE :"usr" LOGIN PASSWORD :'pwd';
CREATE DATABASE :"db" OWNER :"usr";
REVOKE ALL ON DATABASE :"db" FROM PUBLIC;
SQL
}

create_db authdb auth_user "${AUTH_DB_PASSWORD}"
create_db productdb product_user "${PRODUCT_DB_PASSWORD}"
create_db inventorydb inventory_user "${INVENTORY_DB_PASSWORD}"
create_db orderdb order_user "${ORDER_DB_PASSWORD}"
create_db notificationdb notification_user "${NOTIFICATION_DB_PASSWORD}"
