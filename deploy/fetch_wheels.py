"""Stage wheels for the supported Linux x86_64 runtimes on a connected packaging host."""
from pathlib import Path
import subprocess
import sys

dest = Path(__file__).resolve().parents[1] / ".build/linux-wheels"
pip = [sys.executable, "-m", "pip", "download", "--disable-pip-version-check", "--only-binary=:all:", "-d", str(dest)]
subprocess.run([*pip, "--no-deps", "pip==25.3"], check=True)
for version in ("3.12", "3.14"):
    subprocess.run([*pip, "--platform", "manylinux_2_28_x86_64", "--platform", "manylinux_2_17_x86_64",
                    "--platform", "manylinux2014_x86_64", "--implementation", "cp", "--python-version", version,
                    "--abi", "cp" + version.replace(".", ""), "aiohttp==3.14.5"], check=True)
