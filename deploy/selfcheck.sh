#!/bin/sh
set -eu
umask 077
cd "$(dirname "$0")/.."
sh deploy/bootstrap.sh
unset MUSE_VLM_URL MUSE_HAND_LAB
.venv/bin/python -m unittest discover -s relay-server -v
.venv/bin/python deploy/check_cli.py
