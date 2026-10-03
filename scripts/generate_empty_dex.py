"""Generate the deterministic, class-free DEX container used by NativeCore."""
import hashlib
from pathlib import Path
import struct
import zipfile
import zlib

data = bytearray(140)
data[:8] = b"dex\n035\0"
struct.pack_into("<20I", data, 32, 140, 112, 0x12345678, 0, 0, 112,
                 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 28, 112)
struct.pack_into("<I", data, 112, 2)
struct.pack_into("<HHII", data, 116, 0, 0, 1, 0)
struct.pack_into("<HHII", data, 128, 0x1000, 0, 1, 112)
data[12:32] = hashlib.sha1(data[32:]).digest()
struct.pack_into("<I", data, 8, zlib.adler32(data[12:]) & 0xffffffff)
target = Path(__file__).resolve().parents[1] / "Bcore/src/main/assets/empty.jar"
target.parent.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(target, "w", compression=zipfile.ZIP_STORED) as archive:
    archive.writestr(zipfile.ZipInfo("classes.dex", (1980, 1, 1, 0, 0, 0)), data)
