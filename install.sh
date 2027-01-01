#!/bin/sh
# Creates .env with random secrets, then starts NELVIS SMS
set -eu
cd "$(dirname "$0")"
if [ ! -f .env ]; then
  alea() { od -An -N"$1" -tx1 /dev/urandom | tr -d ' \n'; }
  code=$(alea 10)
  umask 077
  sed -e "s|^SMS_ADMIN=.*|SMS_ADMIN=$code|" -e "s|^SMS_SEND_KEY=.*|SMS_SEND_KEY=$(alea 24)|" .env.example > .env
  echo "Code of the web page: $code (kept in .env)"
fi
docker compose up -d --build
echo "Ready: http://127.0.0.1:8085"
