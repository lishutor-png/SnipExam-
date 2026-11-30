#!/usr/bin/env python3
"""
One-time developer key provisioning script for SnipExam S1 (ECDH P-256).

Generates a static secp256r1 (prime256v1) keypair once during development:
- PKCS#8 Base64 private key -> embed in student app (S1KeyProvider.kt)
- Raw 65-byte uncompressed point (Base64URL / Hex) and X.509 SPKI PEM/Base64 -> embed in QR Generator

Do NOT run this at runtime or per installation.
"""

import base64
import hashlib
import os
import subprocess
import sys
import tempfile


def main() -> None:
    key_id = sys.argv[1] if len(sys.argv) > 1 else "A1"
    with tempfile.TemporaryDirectory() as tmpdir:
        priv_pem = os.path.join(tmpdir, "priv.pem")
        priv_p8 = os.path.join(tmpdir, "priv_p8.der")
        pub_der = os.path.join(tmpdir, "pub.der")
        pub_pem = os.path.join(tmpdir, "pub.pem")

        subprocess.run(
            ["openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", priv_pem],
            check=True,
        )
        subprocess.run(
            ["openssl", "pkcs8", "-topk8", "-nocrypt", "-in", priv_pem, "-outform", "DER", "-out", priv_p8],
            check=True,
        )
        subprocess.run(
            ["openssl", "ec", "-in", priv_pem, "-pubout", "-outform", "DER", "-out", pub_der],
            check=True,
        )
        subprocess.run(
            ["openssl", "ec", "-in", priv_pem, "-pubout", "-out", pub_pem],
            check=True,
        )

        with open(priv_p8, "rb") as f:
            p8_bytes = f.read()
        with open(pub_der, "rb") as f:
            pub_bytes = f.read()
        with open(pub_pem, "r", encoding="utf-8") as f:
            pub_pem_text = f.read().strip()

        if len(pub_bytes) != 91 or pub_bytes[26] != 0x04:
            raise RuntimeError(f"Unexpected P-256 SPKI layout (len={len(pub_bytes)})")

        raw_point = pub_bytes[26:]
        print(f"KEY_ID={key_id}")
        print(f"STUDENT_EMBEDDED_PKCS8_B64={base64.b64encode(p8_bytes).decode()}")
        print(f"GENERATOR_PUBLIC_RAW65_B64URL={base64.urlsafe_b64encode(raw_point).rstrip(b'=').decode()}")
        print(f"GENERATOR_PUBLIC_RAW65_HEX={raw_point.hex()}")
        print(f"GENERATOR_PUBLIC_SPKI_B64={base64.b64encode(pub_bytes).decode()}")
        print(f"PUBLIC_SPKI_SHA256={hashlib.sha256(pub_bytes).hexdigest()}")
        print(pub_pem_text)


if __name__ == "__main__":
    main()
