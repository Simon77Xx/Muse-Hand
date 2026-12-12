#!/bin/sh
# Called at the root by selfcheck.sh and start.sh. No apt/sudo, including on minimal Ubuntu.
set -eu
umask 077
if [ -f wheels/pip-25.3-py3-none-any.whl ]; then
    python3 -m venv --without-pip .venv
    export PYTHONPATH="$PWD/wheels/pip-25.3-py3-none-any.whl"
else
    python3 -m venv .venv
fi
export PIP_DISABLE_PIP_VERSION_CHECK=1
if [ -d wheels ] && .venv/bin/python -m pip install --no-index --find-links=./wheels -r relay-server/requirements.txt; then
    echo "Installed dependencies from bundled wheels."
else
    .venv/bin/python -m pip install --only-binary=:all: -r relay-server/requirements.txt
fi
.venv/bin/python -c 'import aiohttp; print("aiohttp", aiohttp.__version__)'
