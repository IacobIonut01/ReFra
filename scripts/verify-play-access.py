#!/usr/bin/env python3
"""Fail fast when the Google Play service account cannot publish.

Exchanges the service account key in SERVICE_ACCOUNT_JSON for an
androidpublisher token, opens an edit for the package and discards it.
Release CI runs this before the bundle build so a revoked key, a deleted
Cloud project or a missing Play Console grant fails in seconds with the
API's own message, instead of after the build.

Usage: SERVICE_ACCOUNT_JSON=... verify-play-access.py <packageName>
"""

import base64
import json
import os
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

SCOPE = "https://www.googleapis.com/auth/androidpublisher"
API = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications"


def fail(message):
    print(f"::error title=Google Play access::{message}")
    sys.exit(1)


def b64url(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def request(url, data=None, method=None, token=None):
    req = urllib.request.Request(url, data=data, method=method)
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            body = resp.read()
    except urllib.error.HTTPError as e:
        body = e.read()
    try:
        return json.loads(body or b"{}")
    except ValueError:
        return {"raw": body.decode(errors="replace")}


def describe(resp):
    error = resp.get("error")
    if isinstance(error, dict):
        return error.get("message") or json.dumps(error)
    return resp.get("error_description") or error or resp.get("raw") or json.dumps(resp)


def sign(message, private_key):
    with tempfile.TemporaryDirectory() as tmp:
        key_path = os.path.join(tmp, "key.pem")
        fd = os.open(key_path, os.O_WRONLY | os.O_CREAT, 0o600)
        with os.fdopen(fd, "w") as f:
            f.write(private_key)
        return subprocess.run(
            ["openssl", "dgst", "-sha256", "-sign", key_path, "-binary"],
            input=message, capture_output=True, check=True,
        ).stdout


def main():
    if len(sys.argv) != 2:
        print(__doc__, file=sys.stderr)
        sys.exit(2)
    package = sys.argv[1]
    raw = os.environ.get("SERVICE_ACCOUNT_JSON", "").strip()
    if not raw:
        fail("SERVICE_ACCOUNT_JSON is empty. Add the Play service account key as a repository secret.")
    try:
        account = json.loads(raw)
        email, private_key = account["client_email"], account["private_key"]
    except (ValueError, KeyError) as e:
        fail(f"SERVICE_ACCOUNT_JSON is not a service account key ({type(e).__name__}: {e}).")
    token_uri = account.get("token_uri", "https://oauth2.googleapis.com/token")
    print(f"Service account {email} (project {account.get('project_id', '?')})")

    now = int(time.time())
    header = b64url(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
    claims = b64url(json.dumps({
        "iss": email, "scope": SCOPE, "aud": token_uri, "iat": now, "exp": now + 600,
    }).encode())
    signing_input = f"{header}.{claims}".encode()
    assertion = f"{header}.{claims}.{b64url(sign(signing_input, private_key))}"

    token_resp = request(token_uri, urllib.parse.urlencode({
        "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
        "assertion": assertion,
    }).encode())
    token = token_resp.get("access_token")
    if not token:
        fail(f"Token exchange failed for {email}: {describe(token_resp)}")

    edits = f"{API}/{urllib.parse.quote(package)}/edits"
    edit = request(edits, data=b"", method="POST", token=token)
    edit_id = edit.get("id")
    if not edit_id:
        fail(f"Opening a Play edit for {package} as {email} failed: {describe(edit)}")
    request(f"{edits}/{edit_id}", method="DELETE", token=token)
    print(f"Play access OK: opened and discarded edit {edit_id} for {package}")


if __name__ == "__main__":
    main()
