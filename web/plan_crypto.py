"""Cifrado del plan (.shifter). La app Android lo lee con PlanCrypto.kt (misma clave y formato).

Formato: {"format": "shifter-plan", "enc": 1, "nonce": b64, "data": b64, "tag": b64}
- data = zlib(JSON del plan) XOR flujo HMAC-SHA256(k_enc, nonce || contador de 4 bytes)
- tag  = HMAC-SHA256(k_mac, nonce || data): si el archivo se toca, no se abre.
Solo usa la biblioteca estándar (sin dependencias). La clave va dentro de la web y de la app: impide leer el
archivo con un editor o en una vista previa de WhatsApp, pero quien tenga el código fuente puede descifrarlo.
"""
import base64
import hashlib
import hmac
import json
import os
import zlib

FORMAT = "shifter-plan"
_MASTER = bytes.fromhex("0aeb5224dc4e57abbdfbbeab408a2ad00654964e53f5b03812551850c3dc7ed8")
_K_ENC = hmac.new(_MASTER, b"shifter-plan/enc", hashlib.sha256).digest()
_K_MAC = hmac.new(_MASTER, b"shifter-plan/mac", hashlib.sha256).digest()


def _stream(nonce, data):
    out = bytearray(len(data))
    for i in range(0, len(data), 32):
        block = hmac.new(_K_ENC, nonce + (i // 32).to_bytes(4, "big"), hashlib.sha256).digest()
        chunk = data[i:i + 32]
        out[i:i + len(chunk)] = bytes(a ^ b for a, b in zip(chunk, block))
    return bytes(out)


def encrypt(plan_text: str) -> str:
    nonce = os.urandom(16)
    data = _stream(nonce, zlib.compress(plan_text.encode("utf-8"), 9))
    tag = hmac.new(_K_MAC, nonce + data, hashlib.sha256).digest()
    b64 = lambda b: base64.b64encode(b).decode("ascii")
    return json.dumps({"format": FORMAT, "enc": 1, "nonce": b64(nonce), "data": b64(data), "tag": b64(tag)})


def is_encrypted(obj) -> bool:
    return isinstance(obj, dict) and obj.get("format") == FORMAT and obj.get("enc") == 1


def decrypt(obj) -> str:
    """Devuelve el JSON del plan; ValueError si el archivo está dañado o no es de Shifter."""
    try:
        nonce = base64.b64decode(obj["nonce"])
        data = base64.b64decode(obj["data"])
        tag = base64.b64decode(obj["tag"])
    except (KeyError, TypeError, ValueError):
        raise ValueError("Plan cifrado dañado")
    if not hmac.compare_digest(tag, hmac.new(_K_MAC, nonce + data, hashlib.sha256).digest()):
        raise ValueError("Plan cifrado dañado o de otra versión")
    return zlib.decompress(_stream(nonce, data)).decode("utf-8")
