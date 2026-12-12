#!/bin/sh
set -eu
umask 077
cd "$(dirname "$0")/.."
if ! .venv/bin/python -c 'import aiohttp' 2>/dev/null; then
    sh deploy/bootstrap.sh
fi
exec .venv/bin/python relay-server/relay.py
