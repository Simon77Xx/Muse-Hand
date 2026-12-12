#!/bin/sh
# Run as the Muse user, never as root on behalf of another account.
set -eu
umask 077
cd "$(dirname "$0")/.."
dest="$HOME/workspace/custom-skills/muse-android-hand"
if [ -e "$dest" ] || [ -L "$dest" ]; then
    echo "Skill destination exists. Review it before updating: $dest" >&2
    exit 1
fi
mkdir -p "$HOME/workspace/custom-skills"
mkdir "$dest"
for file in skill.yaml SKILL.md phone.py; do
    cp "muse-skill/$file" "$dest/$file"
done
python3 "$dest/phone.py" status
echo "Installed files: $dest. Check skill discovery inside Muse."
